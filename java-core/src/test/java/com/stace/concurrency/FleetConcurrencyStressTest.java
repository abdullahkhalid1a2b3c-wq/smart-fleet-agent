package com.stace.concurrency;

import static com.stace.concurrency.ConcurrencyTestSupport.assertNoFailures;
import static com.stace.concurrency.ConcurrencyTestSupport.daemonThreads;
import static com.stace.concurrency.ConcurrencyTestSupport.runConcurrently;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stace.adt.VehicleState;
import com.stace.model.DispatchLog;
import com.stace.model.FleetTelemetry;
import com.stace.model.PickupRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * High-contention stress tests for {@link ConcurrentFleetRepository} and {@link ZoneDispatchWorker}.
 *
 * <p>All tests must run with assertions enabled ({@code -ea}, already configured in Surefire):
 * every repository call runs {@code FleetDispatchGrid.checkRep()}, so an invariant violation in any
 * thread surfaces as an {@link AssertionError} that these tests collect and report.
 *
 * <p>The tests prove nothing by timing: they use barriers to start all threads simultaneously and
 * check invariants that must hold in <em>every</em> interleaving (uniqueness, capacity,
 * conservation of requests), plus deadlock detection through strict timeouts.
 */
class FleetConcurrencyStressTest {

    private static final int TIMEOUT_SECONDS = 10;      // hard limit per test (@Timeout)
    private static final int TASK_TIMEOUT_SECONDS = 8;  // lower, so a deadlock gets a clear message first

    // ======================================================================================
    // Test 1: no duplicate dispatch race
    // ======================================================================================

    @RepeatedTest(5)
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Test 1: 10 threads racing for the same request pool - each request assigned at most once")
    void noDuplicateDispatchUnderRace() throws Exception {
        final int threads = 10;
        final int vehicleCount = 6;
        final int capacity = 3;
        final int requestCount = 40;
        final int totalCapacity = vehicleCount * capacity; // 18 < 40: contention on capacity too

        ConcurrentFleetRepository repo = new ConcurrentFleetRepository(List.of("Z0", "Z1"));
        for (int v = 0; v < vehicleCount; v++) {
            repo.registerVehicle(new VehicleState("V" + v, "Z" + (v % 2), 100.0, capacity));
        }
        Map<String, PickupRequest> pool = new HashMap<>();
        List<String> requestIds = new ArrayList<>();
        for (int r = 0; r < requestCount; r++) {
            PickupRequest request = request("R" + r);
            pool.put(request.getRequestId(), request);
            requestIds.add(request.getRequestId());
            repo.submitRequest(request);
        }

        Map<String, AtomicInteger> successesPerRequest = new ConcurrentHashMap<>();
        DispatchStrategy strategy = DispatchStrategy.mostSpareCapacity(); // everyone picks the same "best" vehicle

        List<Throwable> failures = runConcurrently(threads, TASK_TIMEOUT_SECONDS, index -> {
            List<String> order = new ArrayList<>(requestIds);
            Collections.shuffle(order, new Random(index)); // same pool, different order per thread
            for (String id : order) {
                for (int attempt = 0; attempt < 50; attempt++) {
                    Optional<String> choice = strategy.chooseVehicle(repo.getVehicles(), pool.get(id));
                    if (choice.isEmpty()) {
                        break;                                     // every vehicle is full
                    }
                    if (repo.commitDispatch(id, choice.get())) {
                        successesPerRequest.computeIfAbsent(id, k -> new AtomicInteger()).incrementAndGet();
                        break;
                    }
                    if (repo.getVehicleHolding(id).isPresent()) {
                        break;                                     // another thread won this request
                    }
                }
            }
        });
        assertNoFailures(failures);

        // --- invariants that must hold in every interleaving ---
        List<String> assigned = new ArrayList<>();
        for (VehicleState v : repo.getVehicles()) {
            assertTrue(v.getAssignedCount() <= v.getMaxCapacity(), "capacity exceeded on " + v);
            assigned.addAll(v.getAssignedRequestIds());
        }
        assertEquals(new HashSet<>(assigned).size(), assigned.size(), "a request is assigned twice: " + assigned);
        for (Map.Entry<String, AtomicInteger> e : successesPerRequest.entrySet()) {
            assertEquals(1, e.getValue().get(), "request dispatched more than once: " + e.getKey());
        }
        int totalSuccesses = successesPerRequest.values().stream().mapToInt(AtomicInteger::get).sum();
        assertEquals(assigned.size(), totalSuccesses, "successful commits must equal assigned requests");
        assertEquals(requestCount, assigned.size() + repo.getPendingCount(), "requests were lost or duplicated");
        // Saturation: every failed commit means someone else made progress, so after all threads
        // finish either no request is pending or every vehicle is full.
        assertEquals(Math.min(requestCount, totalCapacity), assigned.size());
    }

    // ======================================================================================
    // Test 2: concurrent telemetry ingestion + zone movement + dispatch evaluation
    // ======================================================================================

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Test 2: producers (telemetry, requests) and consumers (evaluators) run concurrently without CME, deadlock or invariant loss")
    void concurrentTelemetryAndDispatchEvaluation() throws Exception {
        final int zoneCount = 4;
        final int vehicleCount = 8;
        final int producers = 4;
        final int consumers = 3;
        final int requestsPerProducer = 15;
        final int totalRequests = producers * requestsPerProducer;

        List<String> zones = new ArrayList<>();
        for (int z = 0; z < zoneCount; z++) {
            zones.add("Z" + z);
        }
        ConcurrentFleetRepository repo = new ConcurrentFleetRepository(zones);
        for (int v = 0; v < vehicleCount; v++) {
            repo.registerVehicle(new VehicleState("V" + v, zones.get(v % zoneCount), 100.0, 2));
        }

        // Strategy wrapper: simulates slow I/O (as the MAPT HTTP call would be) and records any
        // moment at which the worker thread holds the repository lock while "doing I/O".
        AtomicInteger lockHeldDuringStrategy = new AtomicInteger();
        DispatchStrategy base = DispatchStrategy.mostSpareCapacity();
        DispatchStrategy slowStrategy = (candidates, request) -> {
            if (repo.isLockHeldByCurrentThread()) {
                lockHeldDuringStrategy.incrementAndGet();
            }
            LockSupport.parkNanos(100_000); // 0.1 ms of simulated network latency
            return base.chooseVehicle(candidates, request);
        };

        ExecutorService workerPool = Executors.newFixedThreadPool(zoneCount, daemonThreads("zone-worker"));
        List<ZoneDispatchWorker> workers = new ArrayList<>();
        for (String zone : zones) {
            ZoneDispatchWorker worker = new ZoneDispatchWorker(zone, repo, slowStrategy);
            workers.add(worker);
            workerPool.execute(worker);
        }

        AtomicInteger completed = new AtomicInteger();
        AtomicInteger snapshotChecks = new AtomicInteger();

        List<Throwable> failures = runConcurrently(producers + consumers, TASK_TIMEOUT_SECONDS, index -> {
            if (index < producers) {
                // PRODUCER: sends immutable messages to zone workers; vehicles hop between zones.
                Random random = new Random(100 + index);
                for (int i = 0; i < requestsPerProducer; i++) {
                    workers.get(random.nextInt(zoneCount)).submit(request("R-" + index + "-" + i));
                    for (int t = 0; t < 4; t++) {
                        String vehicleId = "V" + random.nextInt(vehicleCount);
                        int battery = 5 + random.nextInt(96);
                        FleetTelemetry reading = new FleetTelemetry(vehicleId, 0.0, 0.0, battery, List.of());
                        workers.get(random.nextInt(zoneCount)).ingest(reading); // also moves the vehicle
                    }
                }
            } else {
                // CONSUMER: dispatch evaluations + completions, reading snapshots all the time.
                Random random = new Random(200 + index);
                for (int round = 0; round < 150; round++) {
                    List<VehicleState> fleet = repo.getVehicles();
                    Set<String> seen = new HashSet<>();
                    for (VehicleState v : fleet) {
                        assertTrue(v.getAssignedCount() <= v.getMaxCapacity());
                        assertTrue(v.getBatteryPercent() >= 0.0 && v.getBatteryPercent() <= 100.0);
                        for (String id : v.getAssignedRequestIds()) {
                            assertTrue(seen.add(id), "inconsistent snapshot: " + id + " on two vehicles");
                        }
                    }
                    snapshotChecks.incrementAndGet();
                    repo.getVehiclesInZone(zones.get(random.nextInt(zoneCount)));
                    for (PickupRequest pending : repo.getPendingRequests()) {
                        Optional<String> choice = base.chooseVehicle(repo.getVehicles(), pending);
                        choice.ifPresent(vehicleId -> repo.commitDispatch(pending.getRequestId(), vehicleId));
                    }
                    for (VehicleState v : fleet) {
                        for (String id : v.getAssignedRequestIds()) {
                            if (random.nextInt(3) == 0 && repo.completeRequest(id)) {
                                completed.incrementAndGet();
                            }
                        }
                    }
                }
            }
        });
        assertNoFailures(failures); // no CME, no AssertionError from checkRep(), no deadlock (timeout)

        for (ZoneDispatchWorker worker : workers) {
            worker.shutdown();
        }
        for (ZoneDispatchWorker worker : workers) {
            assertTrue(worker.awaitTermination(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS), "worker did not terminate (deadlock?)");
        }
        workerPool.shutdown();

        for (ZoneDispatchWorker worker : workers) {
            assertEquals(0, worker.getRejectedCount(), "unexpected failure: " + worker.getLastFailure().orElse(null));
        }
        assertEquals(0, lockHeldDuringStrategy.get(), "a worker held the repository lock during strategy I/O");
        assertTrue(snapshotChecks.get() > 0);

        // --- final invariants (conservation: every submitted request is pending, assigned or completed) ---
        List<String> assigned = new ArrayList<>();
        for (VehicleState v : repo.getVehicles()) {
            assertTrue(v.getAssignedCount() <= v.getMaxCapacity());
            assigned.addAll(v.getAssignedRequestIds());
        }
        assertEquals(new HashSet<>(assigned).size(), assigned.size(), "duplicate assignment: " + assigned);
        assertEquals(totalRequests, assigned.size() + repo.getPendingCount() + completed.get(),
                "requests were lost or duplicated");
        long dispatchedByWorkers = workers.stream().mapToLong(ZoneDispatchWorker::getDispatchedCount).sum();
        long deferredByWorkers = workers.stream().mapToLong(ZoneDispatchWorker::getDeferredCount).sum();
        assertEquals(totalRequests, dispatchedByWorkers + deferredByWorkers, "every request must be handled once");
    }

    // ======================================================================================
    // Test 3: message passing of immutable DTOs vs shared mutable state
    // ======================================================================================

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Test 3a: FleetTelemetry sent to another thread cannot be changed through the sender's list")
    void telemetryIsImmutableMidFlight() throws Exception {
        List<String> senderList = new ArrayList<>(List.of("O1", "O2"));
        FleetTelemetry message = new FleetTelemetry("V1", 10.0, 20.0, 55, senderList);
        BlockingQueue<FleetTelemetry> channel = new LinkedBlockingQueue<>();
        channel.add(message);

        AtomicBoolean senderDone = new AtomicBoolean();
        AtomicInteger reads = new AtomicInteger();

        List<Throwable> failures = runConcurrently(2, TASK_TIMEOUT_SECONDS, index -> {
            if (index == 0) {
                for (int i = 0; i < 20_000; i++) {               // sender keeps mutating ITS list
                    senderList.add("X" + i);
                    senderList.remove(senderList.size() - 1);
                    senderList.set(0, i % 2 == 0 ? "O1" : "HACK");
                    senderList.set(0, "O1");
                }
                senderList.clear();
                senderDone.set(true);
            } else {
                FleetTelemetry received = channel.take();        // receiver on another thread
                while (!senderDone.get() || reads.get() < 1000) {
                    assertEquals(List.of("O1", "O2"), received.getActiveOrderIds());
                    assertEquals(55, received.getBatteryPercent());
                    assertThrows(UnsupportedOperationException.class, () -> received.getActiveOrderIds().add("HACK"));
                    reads.incrementAndGet();
                }
                assertEquals(List.of("O1", "O2"), received.getActiveOrderIds());
            }
        });
        assertNoFailures(failures);
        assertTrue(reads.get() >= 1000);
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Test 3b: DispatchLog metadata and PickupRequest stay stable while many threads read them")
    void dispatchLogAndRequestAreImmutableMidFlight() throws Exception {
        Map<String, String> senderMap = new HashMap<>();
        senderMap.put("zone", "Z1");
        DispatchLog log = new DispatchLog("L1", "V1", "DISPATCH", Instant.parse("2026-01-01T00:00:00Z"), senderMap);
        PickupRequest request = request("R1");
        int expectedLogHash = log.hashCode();
        int expectedRequestHash = request.hashCode();
        AtomicBoolean senderDone = new AtomicBoolean();

        List<Throwable> failures = runConcurrently(9, TASK_TIMEOUT_SECONDS, index -> {
            if (index == 0) {
                for (int i = 0; i < 20_000; i++) {               // sender mutates its map after "sending"
                    senderMap.put("zone", "HACK" + i);
                    senderMap.put("extra" + i, "x");
                    senderMap.remove("extra" + i);
                }
                senderMap.clear();
                senderDone.set(true);
            } else {
                int reads = 0;
                while (!senderDone.get() || reads < 1000) {
                    assertEquals(Map.of("zone", "Z1"), log.getMetadata());
                    assertThrows(UnsupportedOperationException.class, () -> log.getMetadata().put("k", "v"));
                    assertEquals(expectedLogHash, log.hashCode());
                    assertEquals(expectedRequestHash, request.hashCode());
                    assertEquals("R1", request.getRequestId());
                    assertEquals(3, request.getPriority());
                    reads++;
                }
            }
        });
        assertNoFailures(failures);
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Test 3c: a vehicle copy handed to another thread is isolated from the shared repository")
    void vehicleCopiesAreConfinedToTheirThread() throws Exception {
        ConcurrentFleetRepository repo = new ConcurrentFleetRepository(List.of("Z0", "Z1"));
        for (int v = 0; v < 4; v++) {
            repo.registerVehicle(new VehicleState("V" + v, "Z0", 80.0, 3));
        }

        List<Throwable> failures = runConcurrently(8, TASK_TIMEOUT_SECONDS, index -> {
            for (int round = 0; round < 500; round++) {
                for (VehicleState mine : repo.getVehicles()) { // my private copies
                    mine.moveTo("Z1");
                    mine.drainBattery(10.0);
                    mine.assignRequest("PRIVATE-" + index + "-" + round);
                }
            }
        });
        assertNoFailures(failures);

        for (VehicleState stored : repo.getVehicles()) {       // shared state was never touched
            assertEquals("Z0", stored.getCurrentZone());
            assertEquals(80.0, stored.getBatteryPercent(), 1e-9);
            assertTrue(stored.getAssignedRequestIds().isEmpty());
        }
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    @DisplayName("Worker: messages submitted from many threads are all processed exactly once; submit after shutdown fails")
    void workerProcessesEveryMessageExactlyOnce() throws Exception {
        ConcurrentFleetRepository repo = new ConcurrentFleetRepository(List.of("Z0"));
        repo.registerVehicle(new VehicleState("V0", "Z0", 100.0, 5));
        ZoneDispatchWorker worker = new ZoneDispatchWorker("Z0", repo, DispatchStrategy.mostSpareCapacity());
        ExecutorService workerPool = Executors.newSingleThreadExecutor(daemonThreads("single-worker"));
        workerPool.execute(worker);

        List<Throwable> failures = runConcurrently(8, TASK_TIMEOUT_SECONDS, index -> {
            for (int i = 0; i < 25; i++) {
                worker.submit(request("R-" + index + "-" + i));
            }
        });
        assertNoFailures(failures);

        worker.shutdown();
        assertTrue(worker.awaitTermination(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        workerPool.shutdown();

        assertThrows(IllegalStateException.class, () -> worker.submit(request("LATE")));
        assertEquals(0, worker.getRejectedCount(), "unexpected failure: " + worker.getLastFailure().orElse(null));
        assertEquals(200, worker.getDispatchedCount() + worker.getDeferredCount());
        assertEquals(5, worker.getDispatchedCount());           // only 5 slots exist
        assertEquals(195, repo.getPendingCount());
        assertFalse(repo.getVehicle("V0").orElseThrow().getRemainingCapacity() > 0);
        assertNotNull(repo.getVehicle("V0").orElseThrow().getAssignedRequestIds());
    }

    private static PickupRequest request(String id) {
        return new PickupRequest(id, 10.0, 20.0, 11.0, 21.0, 3, Instant.parse("2026-01-01T10:00:00Z"));
    }
}
