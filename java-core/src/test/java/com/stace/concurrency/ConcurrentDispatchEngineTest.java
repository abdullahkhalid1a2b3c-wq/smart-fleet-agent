package com.stace.concurrency;

import com.stace.adt.FleetDispatchGrid;
import com.stace.adt.VehicleState;
import com.stace.app.MaptAiClient;
import com.stace.dsl.FleetPolicyParserService;
import com.stace.dsl.PolicyParseResult;
import com.stace.model.DispatchLog;
import com.stace.model.FleetTelemetry;
import com.stace.model.PickupRequest;
import com.stace.routing.CityRoadGraph;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Concurrency and thread-safety tests for {@link ConcurrentDispatchEngine},
 * {@link ZoneDispatchWorker}, and {@link DispatchTask} with {@code -ea} enabled.
 */
class ConcurrentDispatchEngineTest {

    @Test
    void concurrentProducersAndWorkers_process60TasksWithZeroRaceConditions() throws Exception {
        MaptAiClient aiClient = new MaptAiClient("http://127.0.0.1:59998/dispatch");

        FleetDispatchGrid grid = new FleetDispatchGrid(List.of("ZONE_ALPHA", "ZONE_BETA", "CHARGE_HUB"));
        for (int v = 0; v < 6; v++) {
            grid.registerVehicle(new VehicleState("VEH-" + v, "ZONE_ALPHA", 80.0 - v * 10, 20));
        }

        CityRoadGraph graph = new CityRoadGraph();
        graph.addRoad("ZONE_ALPHA", "ZONE_BETA", 3.2, false);
        graph.addRoad("ZONE_BETA", "CHARGE_HUB", 2.1, false);

        PolicyParseResult parsed = new FleetPolicyParserService().parse("""
                WHEN battery < 20 THEN DISPATCH "CHARGE_STATION";
                WHEN priority >= 4 AND active_orders < 3 THEN DISPATCH "HIGH_PRIORITY";
                """);
        assertFalse(parsed.hasErrors());

        int totalTasks = 60;
        int producerThreads = 6;
        int tasksPerProducer = totalTasks / producerThreads;

        try (ConcurrentDispatchEngine engine = new ConcurrentDispatchEngine(
                4, grid, graph, parsed.getRules(), aiClient)) {

            ExecutorService producers = Executors.newFixedThreadPool(producerThreads);
            CountDownLatch startGate = new CountDownLatch(1);
            CountDownLatch producersDone = new CountDownLatch(producerThreads);

            for (int p = 0; p < producerThreads; p++) {
                final int producerId = p;
                producers.submit(() -> {
                    try {
                        startGate.await();
                        for (int i = 0; i < tasksPerProducer; i++) {
                            int idx = producerId * tasksPerProducer + i;
                            FleetTelemetry telemetry = new FleetTelemetry(
                                    "VEH-" + (idx % 6),
                                    31.52,
                                    74.35,
                                    (idx % 5 == 0) ? 15 : 75,
                                    List.of()
                            );
                            PickupRequest request = new PickupRequest(
                                    "REQ-" + idx,
                                    31.52,
                                    74.35,
                                    31.55,
                                    74.38,
                                    (idx % 5) + 1,
                                    Instant.now()
                            );
                            engine.submitTask(new DispatchTask(telemetry, request));
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        producersDone.countDown();
                    }
                });
            }

            startGate.countDown();
            assertTrue(producersDone.await(10, TimeUnit.SECONDS), "Producers should finish");
            assertTrue(engine.awaitCompletion(30, TimeUnit.SECONDS), "Workers should process all 60 tasks");
            producers.shutdown();

            assertTrue(engine.getWorkerErrors().isEmpty(),
                    () -> "Unexpected worker errors: " + engine.getWorkerErrors());

            List<DispatchLog> logs = engine.getDispatchLogs();
            assertEquals(totalTasks, logs.size());

            Set<String> loggedRequestIds = new HashSet<>();
            for (DispatchLog log : logs) {
                assertNotNull(log.getLogId());
                assertNotNull(log.getVehicleId());
                assertNotNull(log.getAction());
                assertNotNull(log.getTimestamp());
                String reqId = log.getMetadata().get("requestId");
                assertNotNull(reqId);
                loggedRequestIds.add(reqId);
            }
            assertEquals(totalTasks, loggedRequestIds.size());
        }
    }

    @Test
    void offlineServer_fallsBackToLocalRouterGracefully() throws Exception {
        MaptAiClient offlineClient = new MaptAiClient("http://127.0.0.1:59998/dispatch");
        FleetDispatchGrid grid = new FleetDispatchGrid(List.of("ZONE_ALPHA", "ZONE_BETA"));
        grid.registerVehicle(new VehicleState("VEH-1", "ZONE_ALPHA", 90.0, 5));

        CityRoadGraph graph = new CityRoadGraph();
        graph.addRoad("ZONE_ALPHA", "ZONE_BETA", 4.0, false);

        PolicyParseResult parsed = new FleetPolicyParserService().parse(
                "WHEN battery < 20 THEN DISPATCH \"CHARGE_STATION\";");
        assertFalse(parsed.hasErrors());

        try (ConcurrentDispatchEngine engine = new ConcurrentDispatchEngine(
                2, grid, graph, parsed.getRules(), offlineClient)) {
            FleetTelemetry telemetry = new FleetTelemetry("VEH-1", 31.5, 74.3, 85, List.of());
            PickupRequest request = new PickupRequest("REQ-OFFLINE-1", 31.5, 74.3, 31.6, 74.4, 5, Instant.now());
            engine.submitTask(new DispatchTask(telemetry, request));

            assertTrue(engine.awaitCompletion(10, TimeUnit.SECONDS));
            assertTrue(engine.getWorkerErrors().isEmpty());

            List<DispatchLog> logs = engine.getDispatchLogs();
            assertEquals(1, logs.size());
            assertEquals("LOCAL_ROUTER_FALLBACK", logs.get(0).getMetadata().get("source"));
        }
    }

    @Test
    void dispatchTask_failFastOnNullArguments() {
        FleetTelemetry telemetry = new FleetTelemetry("V-1", 31.5, 74.3, 50, List.of());
        PickupRequest request = new PickupRequest("R-1", 31.5, 74.3, 31.6, 74.4, 3, Instant.now());
        assertThrows(IllegalArgumentException.class, () -> new DispatchTask(null, request));
        assertThrows(IllegalArgumentException.class, () -> new DispatchTask(telemetry, null));
    }
}
