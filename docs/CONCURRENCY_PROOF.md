# Concurrency Proof: Thread-Safety, Race Freedom and Deadlock Freedom

Smart Fleet Agent (STACE) - `java-core`, packages `com.stace.adt` and `com.stace.concurrency`.

This document argues, step by step, that the dispatch core is free of data races and of the
check-then-act race that used to double-dispatch requests, and that it cannot deadlock. Every claim
points to the class that implements it and to the test that exercises it (section 7).

## 0. Scope and standing assumptions

| Component | Thread-safe? | How |
|---|---|---|
| `VehicleState`, `FleetDispatchGrid` (`com.stace.adt`) | **No, by design** | Plain mutable ADTs; they are made safe by *confinement* (section 1). |
| `ConcurrentFleetRepository` | Yes | The only holder of the grid; one `ReentrantReadWriteLock`. |
| `ZoneDispatchWorker` | Yes | Message passing through a `BlockingQueue`; shares state only via the repository. |
| `DispatchStrategy` implementations (router, MAPT HTTP client) | Must be | They receive copies and run with no lock held. |
| `FleetTelemetry`, `PickupRequest`, `DispatchLog` | Yes | Immutable. |

Assumptions: (A1) nobody keeps a second reference to the `FleetDispatchGrid` that the repository
creates (the constructor creates it; no getter exists). (A2) The Java Memory Model (JLS chapter 17)
is respected. (A3) The `mutator` passed to `ConcurrentFleetRepository.updateVehicle` is short,
non-blocking and does not call back into the repository (documented precondition).

## 1. Concurrency architecture

Four mechanisms are combined; each one covers a different kind of data.

```
 producers (any thread)                       zone worker threads                      shared state
 -----------------------                     --------------------                    ------------------------------
 immutable messages                          one thread per worker                   ConcurrentFleetRepository
 PickupRequest / FleetTelemetry  --queue-->  ZoneDispatchWorker.run()  --calls-->      +-- ReentrantReadWriteLock
        (message passing)                    1. snapshot (read lock)                    +-- FleetDispatchGrid (private)
                                             2. strategy (NO lock; may do HTTP I/O)           +-- VehicleState (private)
                                             3. commitDispatch (write lock, atomic)
```

1. **Immutability / message passing.** `PickupRequest`, `FleetTelemetry` and `DispatchLog` have only
   `private final` fields and defensive copies in and out (Phase 0/1). They cross thread boundaries
   through `LinkedBlockingQueue`, so nothing mutable is shared between producer and worker.
2. **Confinement.** The mutable `FleetDispatchGrid` (with all its `VehicleState` objects) is a
   `private final` field of `ConcurrentFleetRepository` and never escapes: queries return *copies*
   (`VehicleState.copy()`) or immutable snapshots. A copy lives in exactly one thread.
3. **Monitor-style locking.** One `ReentrantReadWriteLock` guards the grid: queries take the read
   lock, mutations the write lock. Every public repository method is exactly one critical section.
   `ZoneDispatchWorker` additionally uses a `synchronized (enqueueLock)` block so that "accepting?"
   and "enqueue" are atomic with respect to `shutdown()`.
4. **Thread-safe collections and atomics.** The worker inbox is a `LinkedBlockingQueue` (internal
   locks, happens-before between `add` and `take`); counters are `AtomicLong`; termination is
   signalled with a `CountDownLatch`. (No `ConcurrentHashMap` is needed in production code because
   the only shared map lives inside the confined grid; the tests use it for their own bookkeeping.)

**Pattern: snapshot - decide - validate-and-commit.** A strategy may be slow (HTTP call to the
Python MAPT server), so it must not run under the lock. The worker therefore decides from a
*snapshot* and then asks the repository to **re-validate and apply** the decision in one write-lock
section (`commitDispatch`). A stale decision is harmless: it returns `false` and the worker retries
(at most `ZoneDispatchWorker.MAX_DISPATCH_ATTEMPTS = 3` times).

## 2. Inventory of shared mutable state and its guard

| # | Variable | Declared in | Shared by | Guard (the only way to touch it) |
|---|---|---|---|---|
| S1 | `zones : Set<String>` | `FleetDispatchGrid` | all repository callers | `ConcurrentFleetRepository.lock` (via the repository, never directly) |
| S2 | `vehicles : Map<String, VehicleState>` | `FleetDispatchGrid` | same | same lock |
| S3 | `pendingRequests : Map<String, PickupRequest>` | `FleetDispatchGrid` | same | same lock |
| S4 | `currentZone`, `batteryPercent`, `assignedRequestIds` of every *stored* `VehicleState` | `VehicleState` | same | same lock (part of the grid's representation) |
| S5 | `VehicleState` *copies* returned to callers | `VehicleState` | **nobody** | thread-confined: a copy is reachable only by the thread that received it |
| S6 | `grid`, `lock` references | `ConcurrentFleetRepository` | all | `private final`; safely published by the final-field guarantee (JLS 17.5) |
| S7 | `accepting : boolean` | `ZoneDispatchWorker` | producers + `shutdown()` | `synchronized (enqueueLock)` |
| S8 | `inbox : BlockingQueue<Object>` | `ZoneDispatchWorker` | producers + worker thread | the queue's own internal locks |
| S9 | `dispatched`, `deferred`, `rejected`, `lastFailure` | `ZoneDispatchWorker` | worker + readers | `AtomicLong` / `AtomicReference` |
| S10 | `terminated` | `ZoneDispatchWorker` | worker + waiters | `CountDownLatch` |
| S11 | `ASSERTIONS_ENABLED` | `VehicleState`, `FleetDispatchGrid` | all | `static final`, written once in class initialisation (JLS 12.4) |

Everything else (`vehicleId`, `maxCapacity`, `zoneId`, `repository`, `strategy`, all fields of the
DTOs) is `final` and immutable, or a local variable of one thread.

## 3. Data-race freedom

**Definition (JLS 17.4.5).** A data race is a pair of conflicting accesses (same variable, at least
one write) not ordered by happens-before. A program is data-race free if no execution contains one.

**Lemma 1 (confinement of the grid).** Under A1, the only code that can reach S1-S4 is the body of
a `ConcurrentFleetRepository` method. *Proof.* `grid` is created in the repository constructor and
stored in a `private final` field; no method returns it, and every grid method that returns a
`VehicleState` returns `copy()`. Every collection returned is a new unmodifiable collection or an
immutable snapshot (`List.copyOf`, `Collections.unmodifiableSet(new LinkedHashSet<>(...))`). Hence no
reference to S1-S4 leaves the repository. (Tested: `FleetDispatchGridTest` rep-exposure audit.)

**Lemma 2 (every access is inside the lock).** Every public method of `ConcurrentFleetRepository`
acquires the read or the write lock before its first access to `grid` and releases it in a `finally`
block. Queries only *read* (they call grid methods that never mutate; `getVehicle*` copies);
mutations hold the write lock. *Proof.* By inspection of the public methods; `applyTelemetry` delegates to `updateVehicle` (which locks), and
the only method that does not lock is `isLockHeldByCurrentThread()`, which touches no shared data.

**Lemma 3 (lock gives happens-before).** For a `ReentrantReadWriteLock`, a release of the write lock
happens-before every later acquisition (read or write) of the lock, and the write lock excludes all
other holders (java.util.concurrent.locks contract). So two critical sections touching S1-S4 are
either both read-only (no conflicting write) or ordered by happens-before.

**Lemma 4 (copies are thread-confined).** A `VehicleState` copy is created inside a critical
section, handed to exactly one caller and not stored anywhere shared. The caller may mutate it
freely; this cannot conflict with any other thread's access. (Tested: `vehicleCopiesAreConfinedToTheirThread`.)

**Lemma 5 (safe hand-off of immutable messages).** `BlockingQueue.add` happens-before the
corresponding `take`, so the worker sees a fully constructed message; the DTOs have only `final`
fields and copy mutable inputs, so even an unsynchronised reader cannot observe a changed or
half-built value (JLS 17.5). (Tested: `telemetryIsImmutableMidFlight`, `dispatchLogAndRequestAreImmutableMidFlight`.)

**Theorem 1 (data-race freedom).** There is no data race on S1-S11.
*Proof.* S1-S4: by Lemmas 1-3 each access is inside a lock-protected section, and any two sections
that conflict are ordered by happens-before. S5: Lemma 4. S6/S11: final / class-initialisation
publication. S7: every read and write is inside `synchronized (enqueueLock)` (`enqueue`, `shutdown`).
S8-S10: the types are thread-safe and their operations are linearizable by contract. Immutable data:
Lemma 5. All remaining variables are locals. Hence every pair of conflicting accesses is ordered by
happens-before. QED.

## 4. Atomicity: why double dispatch is impossible

### 4.1 The original bug as an interleaving

`FleetDispatchGrid.dispatchRequest(r, v)` performs three steps: (1) *check* `r` is pending,
(2) `vehicle.assignRequest(r)` (which checks capacity), (3) `pendingRequests.remove(r)`. If two
workers run it without mutual exclusion, or if they check in one lock section and act in another:

| Step | Worker A (`R1 -> V1`) | Worker B (`R1 -> V2`) |
|---|---|---|
| 1 | check: `R1` pending - yes | |
| 2 | | check: `R1` pending - yes |
| 3 | `V1.assignRequest(R1)` | |
| 4 | | `V2.assignRequest(R1)` - succeeds, `R1` is now on two vehicles |
| 5 | `pending.remove(R1)` | `pending.remove(R1)` |
| 6 | `checkRep()`: `AssertionError: request assigned to several vehicles: R1` | |

The same pattern overfills a one-slot vehicle (`IllegalStateException: Vehicle V1 is full`). Both
variants are reproduced in `GridRaceBugRegressionTest` (A1, A2) and logged in `BUG_FIX_LOG.md`.

### 4.2 The invariants

The grid's representation invariant contains
**I1** a request id is held by at most one vehicle;
**I2** a request id is never both pending and held;
**I3** `assignedRequestIds.size() <= maxCapacity` for every vehicle (`VehicleState.checkRep`).

### 4.3 Theorems

Let a *dispatch* be a call `commitDispatch(r, v)` that returns `true`.

**Lemma 6 (commit is one critical section).** `commitDispatch` acquires the write lock once, performs
check (`r` pending, `v` has room) and act (`assign`, `remove from pending`) without releasing it, and
releases it in `finally`. By Lemma 3 no other repository operation interleaves with it.

**Theorem 2 (no double dispatch).** Between two submissions of the same request id, at most one
`commitDispatch(r, .)` returns `true`.
*Proof.* A successful commit removes `r` from `pendingRequests` and adds it to one vehicle in the
same critical section (Lemma 6). A later commit for `r` runs in a later critical section; by I2 `r`
is no longer pending, so the check fails and it returns `false` without changing anything. The only
way `r` becomes pending again is a new `submitRequest(r)`, which the grid rejects while `r` is pending
or held, and which is possible after `completeRequest(r)` only for a *new* request life cycle. QED.

**Theorem 3 (capacity is never exceeded).** For every vehicle and every reachable state,
`assignedCount <= maxCapacity`.
*Proof.* The count increases only in `VehicleState.assignRequest`, which throws if
`size >= maxCapacity`; the call happens inside a write-lock section that also contains every other
modification of that vehicle, so the size check and the `add` cannot be separated by another thread
(Lemma 6). The constructor and `updateVehicle` validate I3 as well. QED.

**Theorem 4 (conservation).** Every submitted request is, at every moment visible through the
repository, exactly one of: pending, held by exactly one vehicle, or completed (removed).
*Proof.* `submitRequest` creates *pending*; `commitDispatch` moves *pending -> held* atomically;
`completeRequest` moves *held -> completed* atomically (exactly one of several concurrent callers
succeeds, because the first removal makes the check fail for the others). No other operation changes
membership. Snapshots (`getVehicles`) are taken under one read lock, so they never show a request
on two vehicles (consistent snapshot). QED.

**Theorem 5 (stale decisions are harmless).** A decision computed from a snapshot without a lock
and later passed to `commitDispatch` cannot violate I1-I3.
*Proof.* `commitDispatch` re-checks the conditions the decision relied on inside the critical
section; if they no longer hold it returns `false` and changes nothing. QED.

## 5. Deadlock freedom

A deadlock needs the four Coffman conditions simultaneously; we show that **hold-and-wait with a
cyclic wait** is impossible.

### 5.1 Lock inventory and rank

| Rank | Lock | Where |
|---|---|---|
| 1 | `enqueueLock` (monitor) | `ZoneDispatchWorker.enqueue`, `shutdown` |
| 2 | queue-internal locks of `LinkedBlockingQueue` | taken inside `inbox.add` / `inbox.take` |
| 3 | `ConcurrentFleetRepository.lock` (read/write) | every repository method |

`VehicleState` and `FleetDispatchGrid` own **no lock**: all vehicle state is protected by the grid
(repository) lock. This is the coarsest end of the *Grid lock -> Vehicle lock* hierarchy: there is no
vehicle lock to order against, so no reverse order can exist. **Rule for future work:** if per-vehicle
locks are ever introduced they must be acquired only while holding rank 3 and in this order
(grid lock, then vehicle lock), never the other way round.

### 5.2 Acquisition order

**Lemma 7 (ordered, never reversed).** The only nested acquisition in the system is
`enqueueLock -> queue-internal lock` (inside `enqueue` and `shutdown`). No code path acquires
`enqueueLock` while holding a queue lock or the repository lock, and no code path acquires a queue
lock while holding the repository lock. *Proof.* By inspection: `ZoneDispatchWorker.run` calls
`inbox.take()` holding nothing, releases it before `handle`, and `handle` acquires only the repository
lock (rank 3) through single repository calls that each release before returning. The repository never
calls back into the worker or the queue.

**Lemma 8 (no nested repository lock, no upgrade).** No repository method calls another locking
method of the repository *while holding the lock* (`applyTelemetry` calls `updateVehicle` before taking
any lock; shared logic is in the grid, which has no locks), and no code path holds
the read lock while requesting the write lock. This matters because `ReentrantReadWriteLock` does
**not** allow a read-to-write upgrade: requesting the write lock while holding the read lock would
block the thread forever on itself. `applyTelemetry` therefore delegates to `updateVehicle`, which
takes the write lock once and from the start.

**Lemma 9 (no lock across blocking or external calls).** (a) The worker waits on its inbox holding no
lock. (b) `DispatchStrategy.chooseVehicle` - the place where the Python MAPT HTTP/process call lives -
is invoked from `tryDispatch` between two separate repository calls, i.e. with **no** lock held; the
snapshot passed to it is a set of private copies. (c) The only client code that runs under the
repository lock is the `mutator` of `updateVehicle`, restricted by precondition A3.
(Tested: Test 2 wraps the strategy in a latency-simulating decorator and asserts
`repo.isLockHeldByCurrentThread()` is never true inside it.)

**Theorem 6 (deadlock freedom).** The system cannot deadlock.
*Proof.* Order the locks by rank. By Lemma 7 every thread that holds a lock requests only locks of
higher rank, and by Lemma 8 it never re-requests or upgrades the repository lock. The wait-for graph
therefore contains no cycle (a cycle would require some thread to hold a high-rank lock while
requesting a lower-rank one). By Lemma 9 no thread holds a lock while waiting for an event that
another thread may only produce after taking that lock (for example a network response or an empty
queue). Without a cycle in the wait-for graph a deadlock cannot occur. QED.

### 5.3 Liveness notes

* **Livelock/retry bound.** A failed commit implies that another thread made progress in between
  (it changed the state); retries are bounded by `MAX_DISPATCH_ATTEMPTS`, so every worker iteration
  terminates.
* **Starvation.** The default non-fair read/write lock avoids writer starvation through its
  queueing heuristics; `new ConcurrentFleetRepository(zones, true)` selects the fair mode if strict
  FIFO acquisition is wanted.
* **Termination.** `shutdown()` enqueues a stop marker; messages queued before it are still
  processed, then `run()` returns and counts the latch down.

## 6. Cost of the design (trade-offs)

* One coarse lock serialises all mutations. This is correct and simple to prove; the critical
  sections are short (no I/O), so contention is acceptable for the expected fleet sizes.
* `checkRep()` is O(vehicles x capacity) and runs under the lock when `-ea` is on (tests only; it
  returns immediately otherwise).
* Snapshots copy vehicles; this is the price of confinement and keeps strategies lock-free.

## 7. Where each claim is tested

| Claim | Test |
|---|---|
| Thm 2, 3, 4 under 10-thread contention | `FleetConcurrencyStressTest.noDuplicateDispatchUnderRace` (x5) |
| Consistent snapshots, no CME, no deadlock, Lemma 9 | `FleetConcurrencyStressTest.concurrentTelemetryAndDispatchEvaluation` |
| Lemma 4, Lemma 5 (message-passing isolation) | `telemetryIsImmutableMidFlight`, `dispatchLogAndRequestAreImmutableMidFlight`, `vehicleCopiesAreConfinedToTheirThread` |
| Worker processes each message once, shutdown semantics | `workerProcessesEveryMessageExactlyOnce` |
| The TOCTOU bug exists in the naive pattern | `GridRaceBugRegressionTest.naivePattern_*` |
| Fix: Thm 2 / 5 under forced interleavings | `fixedCommit_capacityRace_exactlyOneWins`, `fixedCommit_sameRequestTwoVehicles_exactlyOneWins` |
| Atomic completion | `completeRequestIsAtomic` |
| Invariants under randomized races | `randomizedRaces_neverViolateInvariants` (x30), `workersRacingForTheSameVehicles` |

Tests cannot prove the absence of races; they check the invariants of sections 3-5 in many
interleavings (barriers force the hostile ones). The proof above covers all interleavings.
