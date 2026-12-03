# Bug Fix Log - Sprint `bugfix/grid-race-condition`

Smart Fleet Agent (STACE), `java-core`. Each entry follows the same template: symptom and
reproduction, failure output, root-cause localisation, resolution, verification.

| # | Area | Class / method | Kind | Status |
|---|---|---|---|---|
| 1 | Routing | `CityRoadGraph.RoadEdge` constructor, `CityRoadGraph.addRoad` (feeding `RecursiveDetourRouter.searchRecursive`) | Input validation hole + non-atomic mutation | Fixed (Phase 1) |
| 2 | Dispatch concurrency | `FleetDispatchGrid.dispatchRequest` used from two zone workers (check-then-act / TOCTOU) | Race condition | Fixed (Phase 3) |
| 3 | AI model (observation) | `MultiAgentPointerTransformer.forward` (MAPT, Python) | Silent no-op | Documented, **not** changed |

**How the evidence was obtained.** The failure outputs below are real: they were produced by running
the original ("baseline") code in a scratch harness against the JDK 21 runtime with `-ea`. The
Bug #1 baseline is the starter code handed out with the Phase 1 brief. For Bug #2 the original
`ZoneDispatchWorker` source was not part of the files available when this log was written, so the
baseline is the dispatch logic *described in the sprint brief* (check, then act, in separate
sections), reproduced with a stand-alone harness and with the test-local `naiveDispatchBothAtOnce`
in `GridRaceBugRegressionTest`. Line numbers refer to the files as delivered in Phase 2.

---

## Bug #1 - Router/graph: an open road of infinite length makes the target "unreachable"; a rejected `addRoad` leaves stray stations

### Symptom and reproduction steps

*Symptom A.* A road that is open but has distance `Double.POSITIVE_INFINITY` passes validation, and
`RecursiveDetourRouter.findDetourRoute` then reports the destination as **unreachable** (empty list)
although an open road connects it.

*Symptom B.* `addRoad("ST_X", "ST_Y", -5.0, false)` correctly throws `IllegalArgumentException`, but
afterwards the graph contains `ST_X` and `ST_Y` (a half-modified graph that violates the "a failed
call changes nothing" contract).

Reproduction (baseline classes, `Bug1Demo`):

```java
CityRoadGraph g = new CityRoadGraph();
g.addRoad("ST_A", "ST_B", Double.POSITIVE_INFINITY, false);
System.out.println(new RecursiveDetourRouter().findDetourRoute(g, "ST_A", "ST_B"));
CityRoadGraph h = new CityRoadGraph();
try { h.addRoad("ST_X", "ST_Y", -5.0, false); } catch (IllegalArgumentException e) { }
System.out.println(h.getStations());
```

### Failure output (baseline, captured)

```
route A->B over an OPEN road of infinite length = []
addRoad rejected: Distance must be positive.
stations after the REJECTED addRoad = [ST_Y, ST_X]
```

The Phase 1 tests fail against the baseline (`-ea` enabled; JUnit report):

```
CityRoadGraphTest > A rejected addRoad leaves the graph completely unchanged
  => org.opentest4j.AssertionFailedError: expected: <false> but was: <true>
     at com.stace.routing.CityRoadGraphTest.failedAddRoadIsAtomic(CityRoadGraphTest.java:91)

CityRoadGraphTest > addRoad rejects invalid distance Infinity
  => org.opentest4j.AssertionFailedError: Expected java.lang.IllegalArgumentException to be thrown, but nothing was thrown.
     at com.stace.routing.CityRoadGraphTest.addRoadRejectsInvalidDistance(CityRoadGraphTest.java:66)
```

(There is no `AssertionError` from `checkRep()` here: the routing classes use contracts and tests, not
`checkRep`. The failing JUnit assertions are the `-ea`-independent equivalent.)

### Root cause localisation

* **Symptom A - `CityRoadGraph.RoadEdge(String, double, boolean)`**: the guard was
  `distanceKm <= 0.0 || Double.isNaN(distanceKm)`. `+Infinity` is neither, so it was accepted. In
  `RecursiveDetourRouter.searchRecursive` the pruning test `currentDist >= best.minDistance` starts
  with `best.minDistance == +Infinity`; arriving at the target over the infinite road gives
  `Infinity >= Infinity == true`, so the branch is pruned **before** the target is recorded
  (the base case never runs). The data-validation hole turns into a wrong answer in the search.
* **Symptom B - `CityRoadGraph.addRoad`**: it called `addStation(from); addStation(to);` and only
  then `new RoadEdge(to, distanceKm, blocked)`, which performs the validation. The validation ran
  after the mutation, so a failing call had already changed the graph.

### Resolution

* `RoadEdge`: reject non-finite distances: `Double.isNaN(d) || Double.isInfinite(d) || d <= 0.0`.
* `addRoad`: validate first, mutate second (check `from`, build the `RoadEdge` - which validates `to`
  and the distance - then `addStation(from)`, `addStation(to)`, `add(edge)`), so a throwing call
  changes nothing.
* In `RecursiveDetourRouter.searchRecursive` the checks were reordered so the code matches its
  Javadoc: Base Case 1 (target reached, record if `currentDist < best.minDistance`), Base Case 2
  (branch-and-bound pruning), then the loop (Base Case 3 is the empty loop).
* Representation invariant stated in the Javadoc: "every road destination is a registered station".

### Verification

* `CityRoadGraphTest.addRoadRejectsInvalidDistance` (0.0, -0.0, negatives, NaN, +/-Infinity)
* `CityRoadGraphTest.failedAddRoadIsAtomic`
* `RecursiveDetourRouterTest` (all partitions, incl. blocked-only connection, ties, cycles, 1000-station chain)

```
mvn -Dtest=CityRoadGraphTest,RecursiveDetourRouterTest test
```

---

## Bug #2 - `FleetDispatchGrid` / `ZoneDispatchWorker`: TOCTOU race in multi-zone dispatch

### Symptom and reproduction steps

*Symptom.* With two zone workers dispatching concurrently into the same grid, a request is
occasionally assigned to **two vehicles** (grid corruption, `AssertionError` from `checkRep()` under
`-ea`), or a vehicle is **over-filled** and the losing worker thread dies with
`IllegalStateException`, leaving its request undispatched.

*Reproduction* (scratch harness `Bug2Repro`, run with `java -ea`), two variants of the original
logic:

* **Stage 0 - grid shared by two workers with no lock.** Per iteration: new grid, vehicles `V1` (zone
  Z0) and `V2` (zone Z1), one pending request `R1`; worker A calls `dispatchRequest("R1","V1")` and
  worker B calls `dispatchRequest("R1","V2")` released by a `CyclicBarrier`. Repeat until the grid is
  corrupted.
* **Stage 1 - the "fix attempt" that is still wrong.** Check in one read-lock section, release,
  act in a later write-lock section. A barrier between the two sections forces both workers to
  complete their check before either acts. Setup: `V1` has one free slot, requests `R1` and `R2`
  pending.

### Assertion failure / stack traces (captured, `-ea`)

Stage 0 - observed after 80,326 iterations (non-deterministic; the count varies per run):

```
java.lang.AssertionError: request assigned to several vehicles: R1
	at com.stace.adt.FleetDispatchGrid.checkRep(FleetDispatchGrid.java:516)
	at com.stace.adt.FleetDispatchGrid.getPendingCount(FleetDispatchGrid.java:446)
	at Bug2Repro.main(Bug2Repro.java:27)
```

(The corruption happens in `dispatchRequest`; `checkRep()` reports it at the next public call, which
is why the top frame is `getPendingCount`.)

Stage 1 - deterministic with the barrier:

```
java.lang.IllegalStateException: Vehicle V1 is full (capacity 1).
	at com.stace.adt.VehicleState.assignRequest(VehicleState.java:157)
	at com.stace.adt.FleetDispatchGrid.dispatchRequest(FleetDispatchGrid.java:248)
	at Bug2Repro.lambda$main$2(Bug2Repro.java:49)
```

### Root cause localisation

The defect is in the **dispatch path of the worker together with `FleetDispatchGrid.dispatchRequest`**,
exact method `dispatchRequest(String requestId, String vehicleId)`:

1. it is a three-step *check-then-act* sequence - `pendingRequests.containsKey(requestId)` (check) ->
   `vehicle.assignRequest(requestId)` (act 1, with its own capacity check) ->
   `pendingRequests.remove(requestId)` (act 2) - and `FleetDispatchGrid` is intentionally **not**
   thread-safe, so nothing made the sequence atomic;
2. the workers' own pre-checks ("pending?", "capacity left?") were performed in a *different* critical
   section than the act (time-of-check to time-of-use gap), so even with a lock around each call the
   check result was already stale when used.

Interleaving that breaks invariant I1 ("a request id is held by at most one vehicle"):
worker A checks `R1` pending; worker B checks `R1` pending; A assigns `R1` to `V1`; B assigns `R1` to
`V2`; both remove it from pending; `checkRep()` fails. (Full table in `CONCURRENCY_PROOF.md`, 4.1.)

### Resolution - lock and invariant fix

* New class `ConcurrentFleetRepository` is the **only** holder of the grid and guards it with one
  `ReentrantReadWriteLock` (queries: read lock; mutations: write lock). The grid never escapes;
  `VehicleState` leaves only as copies.
* `commitDispatch(requestId, vehicleId)` performs *check and act inside one write-lock section*
  (still pending? vehicle still has room? then assign and remove). A stale decision returns `false`
  instead of throwing or corrupting state. `completeRequest` and `updateVehicle`
  (read-modify-write on a private copy) follow the same rule, so there are no lost updates.
* `ZoneDispatchWorker` uses *snapshot - decide - validate-and-commit*: snapshot under the read lock,
  call the `DispatchStrategy` (which may do the MAPT HTTP call) with **no lock held**, then
  `commitDispatch`; retry at most 3 times; an unexpected `RuntimeException` is counted and does not
  kill the worker loop.
* Invariants preserved: I1 (one holder), I2 (never pending and held), I3 (capacity). Deadlock
  freedom: single lock, no nesting, no upgrade (proof in `CONCURRENCY_PROOF.md`, section 5).

### Verification tests

```
GridRaceBugRegressionTest
  naivePattern_capacityRace_crashesLoser                       reproduces the bug (stage 1)
  naivePattern_sameRequestTwoVehicles_crashesLoser             reproduces the double dispatch
  fixedCommit_capacityRace_exactlyOneWins                      same forced interleaving, fixed
  fixedCommit_sameRequestTwoVehicles_exactlyOneWins
  completeRequestIsAtomic
  randomizedRaces_neverViolateInvariants   (30 repetitions, 8 threads, checkRep() active)
  workersRacingForTheSameVehicles          (4 real ZoneDispatchWorker threads)
FleetConcurrencyStressTest
  noDuplicateDispatchUnderRace (5 repetitions), concurrentTelemetryAndDispatchEvaluation, ...
```

```
mvn "-Dtest=GridRaceBugRegressionTest" test
```

---

## Observation #3 - MAPT (`MAPT/algorithms/ma_pointer_transformer.py`): discarded `masked_fill` result

**Finding (code reading; not executed here, PyTorch is not installed in the writing environment).**
In `MultiAgentPointerTransformer.forward`, inside the `if self.use_heur_req:` block:

```python
delivery_dist_increment.masked_fill(cur_spaces == vehicles["capacity"], 0)
```

`Tensor.masked_fill` is **not** in-place; its result is discarded, so the line has no effect. The
intent (by the neighbouring code) was to zero the delivery-distance increment for empty vehicles, which
would change `softmask_delivery_diversity_probs`.

**Why it was not changed.** Fixing it (`masked_fill_` or re-assignment) alters the heuristic prior and
therefore the behaviour of already trained models; that is a research decision for the MAPT authors /
Person A, not a bug fix for this sprint. **Suggested fix:**
`delivery_dist_increment = delivery_dist_increment.masked_fill(cur_spaces == vehicles["capacity"], 0)`,
followed by re-evaluating the model.

---

## Lessons learned

1. Check-then-act across two critical sections is not synchronisation; make the check part of the act.
2. Never hold a lock while calling slow or external code (the MAPT HTTP call): snapshot, decide,
   then validate-and-commit.
3. Validate before mutating; a rejected call must leave the object untouched.
4. Keep `checkRep()`/`-ea` on in tests: it turned a silent double dispatch into a loud failure.
