package com.stace.concurrency;

import static com.stace.concurrency.ConcurrencyTestSupport.assertNoFailures;
import static com.stace.concurrency.ConcurrencyTestSupport.runConcurrently;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stace.adt.FleetDispatchGrid;
import com.stace.adt.VehicleState;
import com.stace.model.PickupRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Regression tests for the TOCTOU (time-of-check to time-of-use) race fixed on branch
 * {@code bugfix/grid-race-condition} (see {@code docs/BUG_FIX_LOG.md}, Bug #2).
 *
 * <p><b>The bug.</b> Two zone workers dispatching to the same {@link FleetDispatchGrid} checked
 * "request still pending" and "vehicle has spare capacity" in one lock section (or with no lock at
 * all) and then acted in a later one. Between the check and the act another worker could change the
 * state, so both workers acted on a stale check: the loser crashed with an exception, or - with no
 * lock around the grid at all - both succeeded and {@code checkRep()} failed with
 * "request assigned to several vehicles".
 *
 * <p><b>The fix.</b> {@link ConcurrentFleetRepository#commitDispatch(String, String)} re-validates
 * and acts inside one write-lock section; stale decisions simply return {@code false}.
 *
 * <p><b>How the tests work.</b> A {@link CyclicBarrier} placed exactly between "check" and "act"
 * forces the harmful interleaving deterministically, so the tests do not depend on luck. They
 * require assertions to be enabled ({@code -ea}).
 */
class GridRaceBugRegressionTest {

    private static final int TIMEOUT_SECONDS = 10;
    private static final int TASK_TIMEOUT_SECONDS = 8;

    @Test
    @DisplayName("Guard: this suite is meaningless without -ea, so fail loudly if assertions are off")
    void assertionsMustBeEnabled() {
        boolean enabled = false;
        assert enabled = true; // intentional side effect: only runs when assertions are enabled
        assertTrue(enabled, "Run the tests with -ea (Surefire in pom.xml already does this).");
    }

    // ======================================================================================
    // Part A - reproduce the ORIGINAL bug with the naive check-then-act pattern (documentation)
    // ======================================================================================

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Bug reproduction A1: naive check-then-act overfills a one-slot vehicle (second worker crashes)")
    void naivePattern_capacityRace_crashesLoser() throws Exception {
        FleetDispatchGrid grid = new FleetDispatchGrid(List.of("Z0"));
        grid.registerVehicle(new VehicleState("V1", "Z0", 100.0, 1)); // exactly ONE free slot
        grid.submitRequest(request("R1"));
        grid.submitRequest(request("R2"));

        List<Throwable> failures = naiveDispatchBothAtOnce(grid, "R1", "V1", "R2", "V1");

        assertEquals(1, failures.size(), "exactly one worker must lose the race: " + failures);
        assertInstanceOf(IllegalStateException.class, failures.get(0)); // "Vehicle V1 is full"
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Bug reproduction A2: naive check-then-act dispatches the same request twice (second worker crashes)")
    void naivePattern_sameRequestTwoVehicles_crashesLoser() throws Exception {
        FleetDispatchGrid grid = new FleetDispatchGrid(List.of("Z0", "Z1"));
        grid.registerVehicle(new VehicleState("V1", "Z0", 100.0, 2));
        grid.registerVehicle(new VehicleState("V2", "Z1", 100.0, 2));
        grid.submitRequest(request("R1"));

        List<Throwable> failures = naiveDispatchBothAtOnce(grid, "R1", "V1", "R1", "V2");

        assertEquals(1, failures.size(), "exactly one worker must lose the race: " + failures);
        assertInstanceOf(IllegalArgumentException.class, failures.get(0)); // "Request is not pending: R1"
    }

    /**
     * The ORIGINAL (buggy) worker logic: check under the read lock, release, then act under the
     * write lock. The barrier sits between the two steps and forces both workers to finish their
     * check before either acts - one of the interleavings the scheduler can produce at any time.
     */
    private static List<Throwable> naiveDispatchBothAtOnce(
            FleetDispatchGrid grid, String requestA, String vehicleA, String requestB, String vehicleB)
            throws InterruptedException {
        ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
        CyclicBarrier betweenCheckAndAct = new CyclicBarrier(2);
        String[][] jobs = {{requestA, vehicleA}, {requestB, vehicleB}};

        return runConcurrently(2, TASK_TIMEOUT_SECONDS, index -> {
            String requestId = jobs[index][0];
            String vehicleId = jobs[index][1];

            boolean canDispatch;
            lock.readLock().lock();                                   // ---- CHECK
            try {
                canDispatch = grid.getPendingRequests().stream().anyMatch(r -> r.getRequestId().equals(requestId))
                        && grid.getVehicle(vehicleId).orElseThrow().getRemainingCapacity() > 0;
            } finally {
                lock.readLock().unlock();
            }

            betweenCheckAndAct.await(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS); // both checks done

            if (canDispatch) {
                lock.writeLock().lock();                              // ---- ACT (check is stale!)
                try {
                    grid.dispatchRequest(requestId, vehicleId);
                } finally {
                    lock.writeLock().unlock();
                }
            }
        });
    }

    // ======================================================================================
    // Part B - the FIX under the same forced interleavings
    // ======================================================================================

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Fix B1: same forced interleaving, one-slot vehicle - one commit wins, loser gets false, nothing crashes")
    void fixedCommit_capacityRace_exactlyOneWins() throws Exception {
        ConcurrentFleetRepository repo = new ConcurrentFleetRepository(List.of("Z0"));
        repo.registerVehicle(new VehicleState("V1", "Z0", 100.0, 1));
        repo.submitRequest(request("R1"));
        repo.submitRequest(request("R2"));
        String[] requests = {"R1", "R2"};
        AtomicInteger wins = new AtomicInteger();
        CyclicBarrier betweenSnapshotAndCommit = new CyclicBarrier(2);

        List<Throwable> failures = runConcurrently(2, TASK_TIMEOUT_SECONDS, index -> {
            VehicleState snapshot = repo.getVehiclesInZone("Z0").get(0);   // stale-able snapshot
            assertTrue(snapshot.getRemainingCapacity() > 0);               // both see a free slot
            betweenSnapshotAndCommit.await(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (repo.commitDispatch(requests[index], "V1")) {
                wins.incrementAndGet();
            }
        });

        assertNoFailures(failures);
        assertEquals(1, wins.get());
        assertEquals(1, repo.getVehicle("V1").orElseThrow().getAssignedCount());
        assertEquals(1, repo.getPendingCount());                           // the loser's request is still pending
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Fix B2: same forced interleaving, same request to two vehicles - exactly one assignment")
    void fixedCommit_sameRequestTwoVehicles_exactlyOneWins() throws Exception {
        ConcurrentFleetRepository repo = new ConcurrentFleetRepository(List.of("Z0", "Z1"));
        repo.registerVehicle(new VehicleState("V1", "Z0", 100.0, 2));
        repo.registerVehicle(new VehicleState("V2", "Z1", 100.0, 2));
        repo.submitRequest(request("R1"));
        String[] vehicles = {"V1", "V2"};
        AtomicInteger wins = new AtomicInteger();
        CyclicBarrier betweenCheckAndCommit = new CyclicBarrier(2);

        List<Throwable> failures = runConcurrently(2, TASK_TIMEOUT_SECONDS, index -> {
            assertTrue(repo.getPendingRequests().stream().anyMatch(r -> r.getRequestId().equals("R1")));
            betweenCheckAndCommit.await(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (repo.commitDispatch("R1", vehicles[index])) {
                wins.incrementAndGet();
            }
        });

        assertNoFailures(failures);
        assertEquals(1, wins.get());
        assertEquals(0, repo.getPendingCount());
        int holders = 0;
        for (VehicleState v : repo.getVehicles()) {
            holders += v.isAssigned("R1") ? 1 : 0;
        }
        assertEquals(1, holders, "R1 must be on exactly one vehicle");
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Fix B3: completeRequest is atomic - of 8 threads completing the same request, exactly one succeeds")
    void completeRequestIsAtomic() throws Exception {
        ConcurrentFleetRepository repo = new ConcurrentFleetRepository(List.of("Z0"));
        repo.registerVehicle(new VehicleState("V1", "Z0", 100.0, 1));
        repo.submitRequest(request("R1"));
        assertTrue(repo.commitDispatch("R1", "V1"));
        AtomicInteger successes = new AtomicInteger();

        List<Throwable> failures = runConcurrently(8, TASK_TIMEOUT_SECONDS, index -> {
            if (repo.completeRequest("R1")) {
                successes.incrementAndGet();
            }
        });

        assertNoFailures(failures);
        assertEquals(1, successes.get());
        assertEquals(1, repo.getVehicle("V1").orElseThrow().getRemainingCapacity());
    }

    @RepeatedTest(30)
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Fix B4: 8 threads fire random commits and completions - checkRep() never fails, nothing is lost")
    void randomizedRaces_neverViolateInvariants() throws Exception {
        final int threads = 8;
        final int vehicleCount = 3;
        final int requestCount = 12;
        ConcurrentFleetRepository repo = new ConcurrentFleetRepository(List.of("Z0", "Z1"));
        for (int v = 0; v < vehicleCount; v++) {
            repo.registerVehicle(new VehicleState("V" + v, "Z" + (v % 2), 100.0, 2));
        }
        for (int r = 0; r < requestCount; r++) {
            repo.submitRequest(request("R" + r));
        }
        AtomicInteger commits = new AtomicInteger();
        AtomicInteger completions = new AtomicInteger();

        List<Throwable> failures = runConcurrently(threads, TASK_TIMEOUT_SECONDS, index -> {
            Random random = new Random(1000 + index);
            for (int i = 0; i < 200; i++) {
                String requestId = "R" + random.nextInt(requestCount);
                if (random.nextInt(4) == 0) {
                    if (repo.completeRequest(requestId)) {
                        completions.incrementAndGet();
                    }
                } else if (repo.commitDispatch(requestId, "V" + random.nextInt(vehicleCount))) {
                    commits.incrementAndGet();
                }
            }
        });

        assertNoFailures(failures);
        List<String> assigned = new ArrayList<>();
        for (VehicleState v : repo.getVehicles()) {
            assertTrue(v.getAssignedCount() <= v.getMaxCapacity());
            assigned.addAll(v.getAssignedRequestIds());
        }
        assertEquals(assigned.size(), new java.util.HashSet<>(assigned).size(), "duplicate assignment");
        // A dispatched request leaves "pending" for good (completed requests are gone), so:
        assertEquals(commits.get(), assigned.size() + completions.get(), "commit/complete accounting broke");
        assertEquals(requestCount, repo.getPendingCount() + commits.get(), "requests were lost or duplicated");
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Fix B5: 4 workers on 4 threads fighting over the same 4 vehicles - never more dispatches than slots")
    void workersRacingForTheSameVehicles() throws Exception {
        ConcurrentFleetRepository repo = new ConcurrentFleetRepository(List.of("Z0"));
        for (int v = 0; v < 4; v++) {
            repo.registerVehicle(new VehicleState("V" + v, "Z0", 100.0, 2)); // 8 slots in total
        }
        // Four workers serve the same zone, so every worker sees the same "best" vehicle each time.
        List<ZoneDispatchWorker> workers = new CopyOnWriteArrayList<>();
        for (int w = 0; w < 4; w++) {
            ZoneDispatchWorker worker = new ZoneDispatchWorker("Z0", repo, DispatchStrategy.mostSpareCapacity());
            workers.add(worker);
            Thread thread = new Thread(worker, "worker-" + w);
            thread.setDaemon(true);
            thread.start();
        }

        // 4 producers each send 10 requests to EVERY worker: 160 distinct requests for 8 slots.
        List<Throwable> failures = runConcurrently(4, TASK_TIMEOUT_SECONDS, index -> {
            for (int i = 0; i < 10; i++) {
                for (int w = 0; w < workers.size(); w++) {
                    workers.get(w).submit(request("R-" + index + "-" + i + "-" + w));
                }
            }
        });
        assertNoFailures(failures);
        for (ZoneDispatchWorker worker : workers) {
            worker.shutdown();
        }
        for (ZoneDispatchWorker worker : workers) {
            assertTrue(worker.awaitTermination(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertEquals(0, worker.getRejectedCount(), "worker crashed: " + worker.getLastFailure().orElse(null));
        }

        long dispatched = workers.stream().mapToLong(ZoneDispatchWorker::getDispatchedCount).sum();
        int assigned = repo.getVehicles().stream().mapToInt(VehicleState::getAssignedCount).sum();
        assertTrue(dispatched >= 1 && dispatched <= 8, "dispatched " + dispatched + " requests into 8 slots");
        assertEquals(dispatched, assigned, "worker counters and grid state disagree (double dispatch?)");
        assertEquals(160 - assigned, repo.getPendingCount(), "requests were lost or duplicated");
        for (VehicleState v : repo.getVehicles()) {
            assertTrue(v.getAssignedCount() <= v.getMaxCapacity());
        }
    }

    private static PickupRequest request(String id) {
        return new PickupRequest(id, 10.0, 20.0, 11.0, 21.0, 3, Instant.parse("2026-01-01T10:00:00Z"));
    }
}
