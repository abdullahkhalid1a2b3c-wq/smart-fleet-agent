package com.stace.concurrency;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Shared helpers for the concurrency test classes (test code only). */
final class ConcurrencyTestSupport {

    /** Body of one concurrent task; {@code index} is the thread number, 0-based. */
    @FunctionalInterface
    interface Task {
        void run(int index) throws Exception;
    }

    private ConcurrencyTestSupport() {
    }

    /** Daemon threads, so a deadlocked test can never keep the test JVM alive. */
    static ThreadFactory daemonThreads(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    /**
     * Runs {@code threads} copies of {@code task} on separate threads. All threads wait on a
     * {@link CyclicBarrier} so that they start at the same instant (maximum contention).
     *
     * @return every {@link Throwable} thrown by a task (including {@link AssertionError} from
     *         {@code checkRep()} and {@link java.util.ConcurrentModificationException}); if the
     *         tasks do not finish within {@code timeoutSeconds}, an {@link AssertionError}
     *         describing a suspected deadlock is added
     */
    static List<Throwable> runConcurrently(int threads, int timeoutSeconds, Task task) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(threads, daemonThreads("stress"));
        CyclicBarrier startLine = new CyclicBarrier(threads);
        CountDownLatch done = new CountDownLatch(threads);
        List<Throwable> failures = new CopyOnWriteArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int index = i;
            pool.execute(() -> {
                try {
                    startLine.await(timeoutSeconds, TimeUnit.SECONDS);
                    task.run(index);
                } catch (Throwable t) {
                    failures.add(t);
                } finally {
                    done.countDown();
                }
            });
        }
        boolean finished = done.await(timeoutSeconds, TimeUnit.SECONDS);
        pool.shutdownNow();
        if (!finished) {
            failures.add(new AssertionError("Tasks did not finish within " + timeoutSeconds
                    + "s - suspected deadlock or livelock"));
        }
        return new ArrayList<>(failures);
    }

    /** Throws an {@link AssertionError} (with the first failure as cause) if any task failed. */
    static void assertNoFailures(List<Throwable> failures) {
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError(
                    failures.size() + " concurrent task(s) failed; first failure: " + failures.get(0), failures.get(0));
            for (int i = 1; i < failures.size(); i++) {
                error.addSuppressed(failures.get(i));
            }
            throw error;
        }
    }
}
