package com.stace.concurrency;

import com.stace.adt.VehicleState;
import com.stace.model.FleetTelemetry;
import com.stace.model.PickupRequest;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Worker that serves one city zone. Other threads talk to it only by <em>message passing</em>:
 * they put immutable {@link PickupRequest} and {@link FleetTelemetry} objects into its inbox, and the
 * worker thread processes them one at a time. The worker shares state with other workers only
 * through the {@link ConcurrentFleetRepository}.
 *
 * <p><b>Dispatch protocol (snapshot - decide - validate-and-commit):</b>
 * <ol>
 *   <li>take a snapshot of the vehicles in this zone (short read-lock section);</li>
 *   <li>ask the {@link DispatchStrategy} for a vehicle <b>with no lock held</b> (the strategy may
 *       call the Python MAPT server over HTTP);</li>
 *   <li>commit with {@link ConcurrentFleetRepository#commitDispatch(String, String)}, which
 *       re-checks "still pending" and "vehicle still has room" atomically;</li>
 *   <li>if the commit lost a race, retry with a fresh snapshot, at most
 *       {@value #MAX_DISPATCH_ATTEMPTS} times (so the loop always terminates).</li>
 * </ol>
 *
 * <p>The worker never holds two locks at once and never holds a lock while waiting on its inbox or
 * running the strategy; see {@code docs/CONCURRENCY_PROOF.md}.
 *
 * <p><b>Thread-confinement:</b> the inbox is a {@link BlockingQueue}; counters are atomics;
 * {@code accepting} is guarded by {@code enqueueLock}; everything else is immutable or local to the
 * worker thread.
 */
public final class ZoneDispatchWorker implements Runnable {

    /** Maximum snapshot/commit attempts per request. */
    public static final int MAX_DISPATCH_ATTEMPTS = 3;

    private static final Object STOP = new Object();

    private final String zoneId;
    private final ConcurrentFleetRepository repository;
    private final DispatchStrategy strategy;

    private final BlockingQueue<Object> inbox = new LinkedBlockingQueue<>();
    private final Object enqueueLock = new Object();
    private boolean accepting = true;                 // guarded by enqueueLock
    private final CountDownLatch terminated = new CountDownLatch(1);

    private final AtomicLong dispatched = new AtomicLong();
    private final AtomicLong deferred = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();
    private final AtomicReference<Throwable> lastFailure = new AtomicReference<>();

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
        this.zoneId = zoneId;
        this.repository = repository;
        this.strategy = strategy;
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
     * Message loop: takes messages until the stop marker is reached. A failing message is counted
     * and recorded but never kills the loop.
     *
     * <p><b>Preconditions:</b> called at most once, by one thread.
     * <b>Postconditions:</b> on return, every message enqueued before {@link #shutdown()} was handled.
     */
    @Override
    public void run() {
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

    /**
     * Returns the zone served by this worker.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> non-blank.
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
