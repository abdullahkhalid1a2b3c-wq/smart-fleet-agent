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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Worker that serves one city zone (via {@link ConcurrentFleetRepository} and
 * {@link DispatchStrategy}) or processes {@link DispatchTask}s from a shared
 * {@link BlockingQueue} for {@link ConcurrentDispatchEngine}.
 *
 * <p>In zone-actor mode, other threads talk to it only by <em>message passing</em>:
 * they put immutable {@link PickupRequest} and {@link FleetTelemetry} objects into its inbox, and
 * the worker thread processes them one at a time via snapshot-decide-validate-and-commit
 * (retrying at most {@value #MAX_DISPATCH_ATTEMPTS} times on race loss).
 *
 * <p>In {@link ConcurrentDispatchEngine} mode, workers drain {@link DispatchTask}s from a shared
 * {@link BlockingQueue}, evaluate {@link PolicyRule}s, query {@link MaptAiClient} (with
 * {@link com.stace.routing.RecursiveDetourRouter} fallback), update {@link FleetDispatchGrid} under
 * {@code gridLock}, and record immutable {@link DispatchLog} entries.
 *
 * <p><b>Thread-Safety &amp; Confinement:</b> the inbox/taskQueue are {@link BlockingQueue}s;
 * counters are atomics; {@code accepting} is guarded by {@code enqueueLock}; mutable
 * {@link FleetDispatchGrid} access is guarded by {@code gridLock} or
 * {@link ConcurrentFleetRepository}; everything else is immutable or local to the worker thread.
 * See {@code docs/CONCURRENCY_PROOF.md}.
 */
public final class ZoneDispatchWorker implements Runnable {

    /** Maximum snapshot/commit attempts per request. */
    public static final int MAX_DISPATCH_ATTEMPTS = 3;

    private static final Object STOP = new Object();

    // ---- Zone-actor mode fields (develop) ----
    private final String zoneId;
    private final ConcurrentFleetRepository repository;
    private final DispatchStrategy strategy;
    private final BlockingQueue<Object> inbox;
    private final Object enqueueLock = new Object();
    private boolean accepting = true;                 // guarded by enqueueLock
    private final CountDownLatch terminated = new CountDownLatch(1);
    private final AtomicLong dispatched = new AtomicLong();
    private final AtomicLong deferred = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();
    private final AtomicReference<Throwable> lastFailure = new AtomicReference<>();

    // ---- ConcurrentDispatchEngine mode fields (Phase 3) ----
    private final boolean engineMode;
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
     * Creates a worker for one zone. Run it with {@code executor.execute(worker)}.
     *
     * <p><b>Preconditions:</b> {@code zoneId} is non-blank; the other arguments are non-null.
     * <b>Postconditions:</b> an idle worker that accepts messages.
     *
     * @param zoneId     the zone served by this worker
     * @param repository the shared, thread-safe fleet repository
     * @param strategy   the vehicle-selection strategy (invoked with no lock held)
     * @throws IllegalArgumentException if an argument is null or {@code zoneId} is blank
     */
    public ZoneDispatchWorker(String zoneId, ConcurrentFleetRepository repository, DispatchStrategy strategy) {
        if (zoneId == null || zoneId.isBlank() || repository == null || strategy == null) {
            throw new IllegalArgumentException("zoneId must be non-blank; repository and strategy non-null.");
        }
        this.engineMode = false;
        this.zoneId = zoneId;
        this.repository = repository;
        this.strategy = strategy;
        this.inbox = new LinkedBlockingQueue<>();

        this.taskQueue = null;
        this.grid = null;
        this.gridLock = null;
        this.roadGraph = null;
        this.policyRules = null;
        this.policyEvaluator = null;
        this.aiClient = null;
        this.logStore = null;
        this.errorStore = null;
        this.running = null;
        this.completionCallback = null;
    }

    /**
     * Constructs a ZoneDispatchWorker bound to {@link ConcurrentDispatchEngine}'s shared
     * coordination primitives.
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
        this.engineMode = true;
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

        this.zoneId = null;
        this.repository = null;
        this.strategy = null;
        this.inbox = null;
    }

    /**
     * Sends a pickup request to this worker (thread-safe, non-blocking).
     *
     * <p><b>Preconditions:</b> {@code request} is non-null; the worker is not shut down.
     * <b>Postconditions:</b> the request will be processed in FIFO order with other messages.
     *
     * @param request the immutable request
     * @throws IllegalArgumentException if {@code request} is null
     * @throws IllegalStateException    if the worker has been shut down
     */
    public void submit(PickupRequest request) {
        enqueue(request);
    }

    /**
     * Sends a telemetry reading to this worker (thread-safe, non-blocking). When processed, the
     * vehicle is recorded as being in this worker's zone with the reported battery level.
     *
     * <p><b>Preconditions:</b> {@code telemetry} is non-null; the worker is not shut down.
     * <b>Postconditions:</b> the reading will be processed in FIFO order with other messages.
     *
     * @param telemetry the immutable reading
     * @throws IllegalArgumentException if {@code telemetry} is null
     * @throws IllegalStateException    if the worker has been shut down
     */
    public void ingest(FleetTelemetry telemetry) {
        enqueue(telemetry);
    }

    /**
     * Stops accepting messages; messages already queued are still processed, then {@link #run()}
     * returns. Idempotent.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> further {@code submit}/{@code ingest}
     * calls throw {@link IllegalStateException}.
     */
    public void shutdown() {
        if (engineMode) {
            return;
        }
        synchronized (enqueueLock) {
            if (accepting) {
                accepting = false;
                inbox.add(STOP);
            }
        }
    }

    /**
     * Waits until {@link #run()} has finished.
     *
     * <p><b>Preconditions:</b> {@link #shutdown()} has been called (otherwise this times out).
     *
     * @param timeout maximum time to wait
     * @param unit    unit of {@code timeout}
     * @return {@code true} if the worker terminated within the timeout
     * @throws InterruptedException if the calling thread is interrupted while waiting
     */
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        return terminated.await(timeout, unit);
    }

    /**
     * Message/task loop. A failing message is counted and recorded without killing the loop.
     */
    @Override
    public void run() {
        if (engineMode) {
            runEngineLoop();
            return;
        }
        try {
            while (true) {
                Object message = inbox.take();          // no lock of ours is held while waiting
                if (message == STOP) {
                    break;
                }
                try {
                    handle(message);
                } catch (RuntimeException e) {          // Errors (e.g. AssertionError) are not swallowed
                    rejected.incrementAndGet();
                    lastFailure.set(e);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            terminated.countDown();
        }
    }

    private void runEngineLoop() {
        try {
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
        } finally {
            terminated.countDown();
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

    /**
     * Returns the zone served by this worker.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> non-blank in zone-actor mode.
     *
     * @return the zone ID
     */
    public String getZoneId() {
        return zoneId;
    }

    /**
     * Returns how many requests this worker dispatched to a vehicle.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> {@code result >= 0}.
     *
     * @return number of successful dispatches
     */
    public long getDispatchedCount() {
        return dispatched.get();
    }

    /**
     * Returns how many requests were submitted but left pending (no suitable vehicle).
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> {@code result >= 0}.
     *
     * @return number of deferred requests
     */
    public long getDeferredCount() {
        return deferred.get();
    }

    /**
     * Returns how many messages failed (invalid message, unknown vehicle, strategy error).
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> {@code result >= 0}.
     *
     * @return number of rejected messages
     */
    public long getRejectedCount() {
        return rejected.get();
    }

    /**
     * Returns the most recent failure that was counted as rejected.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> read-only.
     *
     * @return the last failure, or empty if there was none
     */
    public Optional<Throwable> getLastFailure() {
        return Optional.ofNullable(lastFailure.get());
    }

    private void enqueue(Object message) {
        if (engineMode) {
            throw new IllegalStateException("enqueue is only supported in zone-actor mode.");
        }
        if (message == null) {
            throw new IllegalArgumentException("message must not be null.");
        }
        synchronized (enqueueLock) {
            if (!accepting) {
                throw new IllegalStateException("Worker for zone " + zoneId + " is shut down.");
            }
            inbox.add(message);                          // unbounded queue: never blocks
        }
    }

    private void handle(Object message) {
        if (message instanceof PickupRequest request) {
            repository.submitRequest(request);
            if (tryDispatch(request)) {
                dispatched.incrementAndGet();
            } else {
                deferred.incrementAndGet();
            }
        } else if (message instanceof FleetTelemetry telemetry) {
            repository.applyTelemetry(zoneId, telemetry);
        } else {
            throw new IllegalStateException("Unsupported message type: " + message.getClass());
        }
    }

    private boolean tryDispatch(PickupRequest request) {
        String requestId = request.getRequestId();
        for (int attempt = 1; attempt <= MAX_DISPATCH_ATTEMPTS; attempt++) {
            List<VehicleState> candidates = repository.getVehiclesInZone(zoneId); // short read lock
            Optional<String> choice = strategy.chooseVehicle(candidates, request); // NO lock held
            if (choice.isEmpty()) {
                return false;
            }
            if (repository.commitDispatch(requestId, choice.get())) {             // atomic check+act
                return true;
            }
            if (repository.getVehicleHolding(requestId).isPresent()) {
                return false;                                                     // someone else won
            }
        }
        return false;
    }
}
