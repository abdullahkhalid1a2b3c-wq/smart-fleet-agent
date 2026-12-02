package com.stace.concurrency;

import com.stace.adt.FleetDispatchGrid;
import com.stace.adt.VehicleState;
import com.stace.app.MaptAiClient;
import com.stace.app.MaptAiClient.AiDispatchDecision;
import com.stace.dsl.DispatchAction;
import com.stace.dsl.PolicyEvaluator;
import com.stace.dsl.PolicyRule;
import com.stace.model.DispatchLog;
import com.stace.model.FleetTelemetry;
import com.stace.model.PickupRequest;
import com.stace.routing.CityRoadGraph;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Worker {@link Runnable} that drains {@link DispatchTask}s from a shared {@link BlockingQueue},
 * evaluates {@link PolicyRule}s, queries {@link MaptAiClient} (with {@link com.stace.routing.RecursiveDetourRouter}
 * fallback), updates {@link FleetDispatchGrid} under {@code gridLock}, and records immutable
 * {@link DispatchLog} entries.
 *
 * <p><b>Thread-Safety Argument:</b>
 * <ul>
 *   <li><b>Immutability:</b> {@link DispatchTask}, {@link FleetTelemetry}, {@link PickupRequest},
 *       {@link PolicyRule}, {@link AiDispatchDecision}, and {@link DispatchLog} are immutable;
 *       {@code policyRules} is an unmodifiable list.</li>
 *   <li><b>Confinement:</b> Per-task evaluation variables ({@code dslMatch}, {@code aiDecision},
 *       {@code metadata}, {@code log}) are confined to the worker thread's stack.</li>
 *   <li><b>Synchronization:</b> {@code taskQueue} is a thread-safe {@link BlockingQueue}; all
 *       accesses to the mutable {@link FleetDispatchGrid} are guarded by {@code gridLock};
 *       {@code logStore} and {@code errorStore} are thread-safe collections; completion signaling
 *       is delegated to {@code completionCallback} inside a {@code finally} block.</li>
 * </ul>
 */
public final class ZoneDispatchWorker implements Runnable {

    private final BlockingQueue<DispatchTask> taskQueue;
    private final FleetDispatchGrid grid;
    private final ReentrantLock gridLock;
    private final CityRoadGraph roadGraph;
    private final List<PolicyRule> policyRules;
    private final PolicyEvaluator policyEvaluator;
    private final MaptAiClient aiClient;
    private final List<DispatchLog> logStore;
    private final Queue<Throwable> errorStore;
    private final AtomicBoolean running;
    private final Runnable completionCallback;

    /**
     * Constructs a ZoneDispatchWorker bound to the engine's shared coordination primitives.
     */
    public ZoneDispatchWorker(
            BlockingQueue<DispatchTask> taskQueue,
            FleetDispatchGrid grid,
            ReentrantLock gridLock,
            CityRoadGraph roadGraph,
            List<PolicyRule> policyRules,
            PolicyEvaluator policyEvaluator,
            MaptAiClient aiClient,
            List<DispatchLog> logStore,
            Queue<Throwable> errorStore,
            AtomicBoolean running,
            Runnable completionCallback) {
        this.taskQueue = taskQueue;
        this.grid = grid;
        this.gridLock = gridLock;
        this.roadGraph = roadGraph;
        this.policyRules = policyRules;
        this.policyEvaluator = policyEvaluator;
        this.aiClient = aiClient;
        this.logStore = logStore;
        this.errorStore = errorStore;
        this.running = running;
        this.completionCallback = completionCallback;
    }

    @Override
    public void run() {
        while (running.get() || !taskQueue.isEmpty()) {
            DispatchTask task;
            try {
                task = taskQueue.poll(50, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
            if (task == null) {
                continue;
            }
            try {
                processTask(task);
            } catch (Throwable t) {
                errorStore.add(t);
            } finally {
                completionCallback.run();
            }
        }
    }

    private void processTask(DispatchTask task) {
        FleetTelemetry telemetry = task.getTelemetry();
        PickupRequest request = task.getRequest();

        // 1. Evaluate immutable DSL policy rules (pure, thread-safe)
        Optional<DispatchAction> dslMatch = policyEvaluator.evaluateFirst(policyRules, telemetry, request);

        // 2. Query MAPT FastAPI bridge (with RecursiveDetourRouter local fallback)
        AiDispatchDecision aiDecision = aiClient.requestDispatch(telemetry, request, roadGraph);

        String finalAction = dslMatch.map(DispatchAction::getTarget)
                .orElse(aiDecision.getRecommendedAction());
        String targetZone = aiDecision.getAssignedZone();

        // 3. Synchronize mutable FleetDispatchGrid updates under gridLock
        String gridStatus;
        gridLock.lock();
        try {
            String vehicleId = telemetry.getVehicleId();
            if (grid.hasVehicle(vehicleId)) {
                if (grid.hasZone(targetZone)) {
                    grid.moveVehicle(vehicleId, targetZone);
                }
                boolean alreadyKnown = isRequestKnown(request.getRequestId());
                if (!alreadyKnown) {
                    grid.submitRequest(request);
                }
                Optional<VehicleState> vehicleOpt = grid.getVehicle(vehicleId);
                if (vehicleOpt.isPresent()
                        && vehicleOpt.get().getAssignedRequestIds().size() < vehicleOpt.get().getMaxCapacity()
                        && isRequestPending(request.getRequestId())) {
                    grid.dispatchRequest(request.getRequestId(), vehicleId);
                    gridStatus = "DISPATCHED";
                } else {
                    gridStatus = "QUEUED";
                }
            } else {
                gridStatus = "UNREGISTERED_VEHICLE";
            }
        } finally {
            gridLock.unlock();
        }

        // 4. Record immutable DispatchLog into thread-safe log store
        Map<String, String> metadata = new HashMap<>();
        metadata.put("requestId", request.getRequestId());
        metadata.put("zone", targetZone);
        metadata.put("source", aiDecision.getSource());
        metadata.put("dslRule", dslMatch.map(DispatchAction::getTarget).orElse("NONE"));
        metadata.put("gridStatus", gridStatus);
        metadata.put("workerThread", Thread.currentThread().getName());

        DispatchLog log = new DispatchLog(
                "LOG-" + UUID.randomUUID(),
                telemetry.getVehicleId(),
                finalAction,
                Instant.now(),
                metadata
        );
        logStore.add(log);
    }

    private boolean isRequestPending(String requestId) {
        for (PickupRequest pending : grid.getPendingRequests()) {
            if (pending.getRequestId().equals(requestId)) {
                return true;
            }
        }
        return false;
    }

    private boolean isRequestKnown(String requestId) {
        if (isRequestPending(requestId)) {
            return true;
        }
        for (VehicleState vehicle : grid.getVehicles()) {
            if (vehicle.isAssigned(requestId)) {
                return true;
            }
        }
        return false;
    }
}
