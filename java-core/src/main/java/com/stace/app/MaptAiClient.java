package com.stace.app;

import com.stace.model.FleetTelemetry;
import com.stace.model.PickupRequest;
import com.stace.routing.CityRoadGraph;
import com.stace.routing.RecursiveDetourRouter;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight HTTP client for the Python MAPT FastAPI bridge ({@code /dispatch}),
 * built on Java 17's standard {@link HttpClient} with a 2-second timeout and
 * deterministic local {@link RecursiveDetourRouter} fallback when offline.
 *
 * <p><b>Thread-Safety:</b> {@link HttpClient} and {@link RecursiveDetourRouter} are
 * thread-safe and stateless with respect to per-request data; one {@code MaptAiClient}
 * instance may be shared safely across worker threads.
 */
public final class MaptAiClient {

    public static final String DEFAULT_ENDPOINT = "http://127.0.0.1:8000/dispatch";
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(2);

    private static final Pattern ACTION_PATTERN = Pattern.compile("\"recommended_action\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ZONE_PATTERN = Pattern.compile("\"assigned_zone\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern CONFIDENCE_PATTERN = Pattern.compile("\"confidence\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)");
    private static final Pattern SOURCE_PATTERN = Pattern.compile("\"source\"\\s*:\\s*\"([^\"]+)\"");

    private final String endpointUrl;
    private volatile HttpClient httpClient;
    private final RecursiveDetourRouter fallbackRouter;

    /**
     * Immutable AI or fallback dispatch recommendation.
     */
    public static final class AiDispatchDecision {
        private final String recommendedAction;
        private final String assignedZone;
        private final double confidence;
        private final String source;

        public AiDispatchDecision(String recommendedAction, String assignedZone, double confidence, String source) {
            if (recommendedAction == null || recommendedAction.isBlank()) {
                throw new IllegalArgumentException("recommendedAction cannot be blank");
            }
            if (assignedZone == null || assignedZone.isBlank()) {
                throw new IllegalArgumentException("assignedZone cannot be blank");
            }
            if (!Double.isFinite(confidence) || confidence < 0.0 || confidence > 1.0) {
                throw new IllegalArgumentException("confidence must be in [0.0, 1.0]");
            }
            if (source == null || source.isBlank()) {
                throw new IllegalArgumentException("source cannot be blank");
            }
            this.recommendedAction = recommendedAction;
            this.assignedZone = assignedZone;
            this.confidence = confidence;
            this.source = source;
        }

        public String getRecommendedAction() {
            return recommendedAction;
        }

        public String getAssignedZone() {
            return assignedZone;
        }

        public double getConfidence() {
            return confidence;
        }

        public String getSource() {
            return source;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof AiDispatchDecision that)) return false;
            return Double.compare(that.confidence, confidence) == 0
                    && Objects.equals(recommendedAction, that.recommendedAction)
                    && Objects.equals(assignedZone, that.assignedZone)
                    && Objects.equals(source, that.source);
        }

        @Override
        public int hashCode() {
            return Objects.hash(recommendedAction, assignedZone, confidence, source);
        }

        @Override
        public String toString() {
            return "AiDispatchDecision{action='" + recommendedAction + "', zone='" + assignedZone
                    + "', confidence=" + confidence + ", source='" + source + "'}";
        }
    }

    /**
     * Creates a client targeting {@value #DEFAULT_ENDPOINT}.
     */
    public MaptAiClient() {
        this(DEFAULT_ENDPOINT);
    }

    /**
     * Creates a client targeting a custom dispatch endpoint URL.
     *
     * @param endpointUrl full HTTP URL of the {@code /dispatch} endpoint
     */
    public MaptAiClient(String endpointUrl) {
        if (endpointUrl == null || endpointUrl.isBlank()) {
            throw new IllegalArgumentException("endpointUrl cannot be null or blank");
        }
        this.endpointUrl = endpointUrl;
        this.fallbackRouter = new RecursiveDetourRouter();
    }

    private HttpClient getOrCreateHttpClient() {
        HttpClient client = this.httpClient;
        if (client == null) {
            synchronized (this) {
                if (this.httpClient == null) {
                    this.httpClient = HttpClient.newBuilder()
                            .connectTimeout(REQUEST_TIMEOUT)
                            .build();
                }
                client = this.httpClient;
            }
        }
        return client;
    }

    /**
     * Queries the Python MAPT FastAPI server for a dispatch decision, falling back
     * gracefully to local {@link RecursiveDetourRouter} / heuristic scoring if the
     * server is unreachable or returns an invalid response.
     *
     * @param telemetry vehicle telemetry (non-null)
     * @param request   pickup request (non-null)
     * @param roadGraph optional road network used for local detour fallback (nullable)
     * @return immutable {@link AiDispatchDecision}
     */
    public AiDispatchDecision requestDispatch(
            FleetTelemetry telemetry,
            PickupRequest request,
            CityRoadGraph roadGraph) {
        if (telemetry == null) {
            throw new IllegalArgumentException("telemetry cannot be null");
        }
        if (request == null) {
            throw new IllegalArgumentException("request cannot be null");
        }

        try {
            String payload = buildJsonPayload(telemetry, request);
            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(endpointUrl))
                    .timeout(REQUEST_TIMEOUT)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();

            HttpResponse<String> response = getOrCreateHttpClient()
                    .send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200 && response.body() != null) {
                AiDispatchDecision parsed = parseJsonResponse(response.body());
                if (parsed != null) {
                    return parsed;
                }
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // Fall through to deterministic local router fallback
        }

        return localFallback(telemetry, request, roadGraph);
    }

    private AiDispatchDecision localFallback(
            FleetTelemetry telemetry,
            PickupRequest request,
            CityRoadGraph roadGraph) {
        if (telemetry.getBatteryPercent() < 20) {
            return new AiDispatchDecision("DISPATCH_CHARGE_STATION", "CHARGE_HUB", 0.90, "LOCAL_ROUTER_FALLBACK");
        }

        String assignedZone = "ZONE_ALPHA";
        if (roadGraph != null) {
            Set<String> stations = roadGraph.getStations();
            if (stations.size() >= 2) {
                List<String> stationList = List.copyOf(stations);
                String start = stationList.get(0);
                String end = stationList.get(stationList.size() - 1);
                List<String> route = fallbackRouter.findDetourRoute(roadGraph, start, end);
                if (!route.isEmpty()) {
                    assignedZone = route.get(route.size() - 1);
                }
            } else if (!stations.isEmpty()) {
                assignedZone = stations.iterator().next();
            }
        }

        String action = request.getPriority() >= 4 ? "DISPATCH_PRIORITY_PICKUP" : "DISPATCH_STANDARD_PICKUP";
        return new AiDispatchDecision(action, assignedZone, 0.75, "LOCAL_ROUTER_FALLBACK");
    }

    private static String buildJsonPayload(FleetTelemetry telemetry, PickupRequest request) {
        return String.format(
                Locale.US,
                "{\"vehicle_id\":\"%s\",\"battery\":%d,\"active_orders\":%d,"
                        + "\"request_id\":\"%s\",\"priority\":%d,"
                        + "\"pickup_lat\":%.6f,\"pickup_lon\":%.6f,"
                        + "\"dropoff_lat\":%.6f,\"dropoff_lon\":%.6f}",
                escapeJson(telemetry.getVehicleId()),
                telemetry.getBatteryPercent(),
                telemetry.getActiveOrderIds().size(),
                escapeJson(request.getRequestId()),
                request.getPriority(),
                request.getPickupLat(),
                request.getPickupLon(),
                request.getDropoffLat(),
                request.getDropoffLon()
        );
    }

    private static AiDispatchDecision parseJsonResponse(String body) {
        Matcher actionM = ACTION_PATTERN.matcher(body);
        Matcher zoneM = ZONE_PATTERN.matcher(body);
        Matcher confM = CONFIDENCE_PATTERN.matcher(body);
        Matcher srcM = SOURCE_PATTERN.matcher(body);

        if (!actionM.find() || !zoneM.find()) {
            return null;
        }
        String action = actionM.group(1);
        String zone = zoneM.group(1);
        double confidence = confM.find() ? Double.parseDouble(confM.group(1)) : 0.80;
        String source = srcM.find() ? srcM.group(1) : "MAPT-CPU";
        return new AiDispatchDecision(action, zone, Math.max(0.0, Math.min(1.0, confidence)), source);
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
