package com.stace.concurrency;

import com.stace.adt.FleetDispatchGrid;
import com.stace.app.MaptAiClient;
import com.stace.dsl.PolicyEvaluator;
import com.stace.dsl.PolicyRule;
import com.stace.model.DispatchLog;
import com.stace.routing.CityRoadGraph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Multi-threaded dispatch engine coordinating a fixed-size {@link ExecutorService} of
 * {@link ZoneDispatchWorker}s over a shared {@link BlockingQueue} of {@link DispatchTask}s.
 *
 * <p><b>Thread-Safety Argument:</b>
 * <ul>
 *   <li><b>Immutability:</b> {@code policyRules} is stored as {@code List.copyOf(policyRules)} of
 *       immutable {@link PolicyRule} AST nodes; {@link DispatchTask} and {@link DispatchLog} are
 *       immutable DTOs; {@link PolicyEvaluator} and {@link MaptAiClient} are stateless/thread-safe.</li>
 *   <li><b>Confinement:</b> Per-task evaluation locals never escape the worker thread.</li>
 *   <li><b>Locking &amp; Synchronization:</b>
 *     <ul>
 *       <li>{@code taskQueue} is a thread-safe {@link LinkedBlockingQueue}.</li>
 *       <li>All reads and writes on the non-thread-safe {@link FleetDispatchGrid} are serialized by
 *           {@code gridLock} ({@link ReentrantLock}).</li>
 *       <li>{@code dispatchLogs} uses {@link Collections#synchronizedList(List)} and {@link #getDispatchLogs()}
 *           returns a defensive {@code List.copyOf} snapshot under the list's monitor.</li>
 *       <li>In-flight task completion is tracked atomically via {@code inFlightCount} and signaled
 *           on {@code idleLock}/{@code allIdle} so {@link #awaitCompletion(long, TimeUnit)} blocks
 *           cleanly without busy-waiting.</li>
 *     </ul>
 *   </li>
 * </ul>
 */
public final class ConcurrentDispatchEngine implements AutoCloseable {

    private final FleetDispatchGrid grid;
    private final ReentrantLock gridLock = new ReentrantLock();
    private final BlockingQueue<DispatchTask> taskQueue = new LinkedBlockingQueue<>();
    private final List<DispatchLog> dispatchLogs = Collections.synchronizedList(new ArrayList<>());
    private final Queue<Throwable> workerErrors = new ConcurrentLinkedQueue<>();

    private final ExecutorService executorService;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final AtomicInteger inFlightCount = new AtomicInteger(0);
    private final ReentrantLock idleLock = new ReentrantLock();
    private final Condition allIdle = idleLock.newCondition();

    /**
     * Creates and starts a ConcurrentDispatchEngine with {@code workerCount} worker threads.
     *
     * <p><b>Preconditions:</b> {@code workerCount >= 1}; {@code grid}, {@code policyRules}, and
     * {@code aiClient} must not be null.
     *
     * @param workerCount number of worker threads in the fixed pool
     * @param grid        shared city dispatch grid (guarded internally by {@code gridLock})
     * @param roadGraph   road network for local detour fallback (nullable)
     * @param policyRules immutable DSL policy rules to evaluate on each task
     * @param aiClient    MAPT HTTP client with local fallback
     */
    public ConcurrentDispatchEngine(
            int workerCount,
            FleetDispatchGrid grid,
            CityRoadGraph roadGraph,
            List<PolicyRule> policyRules,
            MaptAiClient aiClient) {
        if (workerCount < 1) {
            throw new IllegalArgumentException("workerCount must be >= 1");
        }
        if (grid == null) {
            throw new IllegalArgumentException("grid cannot be null");
        }
        if (policyRules == null) {
            throw new IllegalArgumentException("policyRules cannot be null");
        }
        if (aiClient == null) {
            throw new IllegalArgumentException("aiClient cannot be null");
        }

        this.grid = grid;
        List<PolicyRule> immutableRules = List.copyOf(policyRules);
        PolicyEvaluator evaluator = new PolicyEvaluator();
        this.executorService = Executors.newFixedThreadPool(workerCount);

        for (int i = 0; i < workerCount; i++) {
            executorService.submit(new ZoneDispatchWorker(
                    taskQueue,
                    grid,
                    gridLock,
                    roadGraph,
                    immutableRules,
                    evaluator,
                    aiClient,
                    dispatchLogs,
                    workerErrors,
                    running,
                    this::onTaskCompleted
            ));
        }
    }

    /**
     * Submits a {@link DispatchTask} to the thread-safe {@link BlockingQueue}.
     *
     * @param task dispatch task (non-null)
     * @throws IllegalArgumentException if task is null
     * @throws IllegalStateException    if the engine has already been shut down
     */
    public void submitTask(DispatchTask task) {
        if (task == null) {
            throw new IllegalArgumentException("task cannot be null");
        }
        if (!running.get()) {
            throw new IllegalStateException("ConcurrentDispatchEngine is shutting down");
        }
        inFlightCount.incrementAndGet();
        try {
            taskQueue.put(task);
        } catch (InterruptedException ie) {
            inFlightCount.decrementAndGet();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while enqueueing DispatchTask", ie);
        }
    }

    private void onTaskCompleted() {
        if (inFlightCount.decrementAndGet() == 0) {
            idleLock.lock();
            try {
                allIdle.signalAll();
            } finally {
                idleLock.unlock();
            }
        }
    }

    /**
     * Blocks until all currently submitted tasks have finished processing, or the timeout elapses.
     *
     * @param timeout maximum wait duration
     * @param unit    time unit
     * @return {@code true} if all tasks completed within the timeout
     * @throws InterruptedException if interrupted while waiting
     */
    public boolean awaitCompletion(long timeout, TimeUnit unit) throws InterruptedException {
        long deadlineNanos = System.nanoTime() + unit.toNanos(timeout);
        idleLock.lock();
        try {
            while (inFlightCount.get() > 0) {
                long remaining = deadlineNanos - System.nanoTime();
                if (remaining <= 0) {
                    return false;
                }
                allIdle.await(remaining, TimeUnit.NANOSECONDS);
            }
            return true;
        } finally {
            idleLock.unlock();
        }
    }

    /**
     * Returns an immutable snapshot of all recorded {@link DispatchLog}s.
     *
     * @return unmodifiable list of DispatchLogs
     */
    public List<DispatchLog> getDispatchLogs() {
        synchronized (dispatchLogs) {
            return List.copyOf(dispatchLogs);
        }
    }

    /**
     * Returns an immutable snapshot of any unexpected worker exceptions.
     *
     * @return unmodifiable list of Throwables caught by workers
     */
    public List<Throwable> getWorkerErrors() {
        return List.copyOf(workerErrors);
    }

    /**
     * Executes a read operation against {@link FleetDispatchGrid} under {@code gridLock}.
     *
     * @return snapshot count of pending requests
     */
    public int getPendingRequestCount() {
        gridLock.lock();
        try {
            return grid.getPendingRequests().size();
        } finally {
            gridLock.unlock();
        }
    }

    /**
     * Gracefully shuts down the worker pool after draining queued tasks.
     */
    public void shutdown() {
        running.set(false);
        executorService.shutdown();
        try {
            if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
                executorService.shutdownNow();
            }
        } catch (InterruptedException ie) {
            executorService.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        shutdown();
    }
}
