# STACE Smart Fleet Agent

**STACE Smart Fleet Agent** is an autonomous vehicle dispatch simulation that combines a modular **Java 17** core (immutable DTOs, formal ADTs, recursive detour routing, an ANTLR 4 policy DSL, and a multi-threaded dispatch engine) with a lightweight **Python FastAPI** MAPT AI inference bridge.

---

## Architecture Overview

```text
  +-----------------------------------+
  |  FleetTelemetry + PickupRequest   |  (Immutable Input DTOs)
  +-----------------------------------+
                    |
                    v
  +-----------------------------------+
  |     ConcurrentDispatchEngine      |  (BlockingQueue<DispatchTask>
  |       & ZoneDispatchWorker        |   + Fixed ExecutorService Pool)
  +-----------------------------------+
                    |
                    v
  +-----------------------------------+
  |   ANTLR 4 FleetPolicy DSL Engine  |  (FleetPolicyParserService ->
  |         (PolicyEvaluator)         |   Immutable PolicyRule AST)
  +-----------------------------------+
                    |
                    v
  +-----------------------------------+
  |           MaptAiClient            |  (Java 17 HttpClient, 2s timeout)
  |  HTTP POST -> Python MAPT :8000   |
  |  Offline Fallback ->              |
  |    RecursiveDetourRouter          |
  +-----------------------------------+
                    |
                    v
  +-----------------------------------+
  |         FleetDispatchGrid         |  (Guarded by ReentrantLock /
  |   (& ConcurrentFleetRepository)   |   ReentrantReadWriteLock)
  +-----------------------------------+
                    |
                    v
  +-----------------------------------+
  |      Immutable DispatchLog        |  (Thread-Safe Log Store)
  +-----------------------------------+
```

---

## Repository Structure

```text
smart-fleet-agent/
├── README.md
├── docs/
│   ├── BUG_FIX_LOG.md
│   ├── CONCURRENCY_PROOF.md
│   └── uml/                                  # PlantUML sources, rendered SVGs/PNGs, and class diagrams
├── MAPT/
│   └── ai_server.py                          # Lightweight FastAPI bridge (GET /health, POST /dispatch)
└── java-core/
    ├── pom.xml                               # Maven 3 + Java 17 + ANTLR 4.13.2 + JUnit 5 (-ea enabled)
    └── src/
        ├── main/
        │   ├── antlr4/com/stace/dsl/
        │   │   └── FleetPolicy.g4            # ANTLR 4 grammar for fleet dispatch rules
        │   └── java/com/stace/
        │       ├── model/                    # Immutable DTOs
        │       │   ├── DispatchLog.java
        │       │   ├── FleetTelemetry.java
        │       │   └── PickupRequest.java
        │       ├── adt/                      # Formal ADTs (AF, RI, checkRep())
        │       │   ├── FleetDispatchGrid.java
        │       │   └── VehicleState.java
        │       ├── routing/                  # Directed road network & recursive planner
        │       │   ├── CityRoadGraph.java
        │       │   └── RecursiveDetourRouter.java
        │       ├── dsl/                      # Immutable AST, visitor, parser & evaluator
        │       │   ├── ComparisonExpr.java
        │       │   ├── ConditionExpr.java
        │       │   ├── DispatchAction.java
        │       │   ├── FleetPolicyAstBuilder.java
        │       │   ├── FleetPolicyParserService.java
        │       │   ├── LogicalExpr.java
        │       │   ├── PolicyEvaluator.java
        │       │   ├── PolicyParseResult.java
        │       │   └── PolicyRule.java
        │       ├── concurrency/              # Multi-threaded dispatch & synchronization
        │       │   ├── ConcurrentDispatchEngine.java
        │       │   ├── ConcurrentFleetRepository.java
        │       │   ├── DispatchStrategy.java
        │       │   ├── DispatchTask.java
        │       │   └── ZoneDispatchWorker.java
        │       └── app/                      # HTTP AI bridge client & live demo
        │           ├── Main.java
        │           └── MaptAiClient.java
        └── test/java/com/stace/
            ├── model/                        # DispatchLogTest, FleetTelemetryTest, PickupRequestTest
            ├── adt/                          # FleetDispatchGridTest, VehicleStateTest
            ├── routing/                      # CityRoadGraphTest, RecursiveDetourRouterTest
            ├── dsl/                          # FleetPolicyParserTest
            └── concurrency/                  # ConcurrencyTestSupport, ConcurrentDispatchEngineTest,
                                              # FleetConcurrencyStressTest, GridRaceBugRegressionTest
```

---

## Software Construction Principles Implemented

| Principle | Implementation in STACE |
| :--- | :--- |
| **Immutability & Contracts** | `FleetTelemetry`, `PickupRequest`, `DispatchLog`, `DispatchTask`, and all `PolicyRule` / `ConditionExpr` AST nodes are `final` with `private final` fields, defensive copies, fail-fast `IllegalArgumentException` validation, and Javadoc Preconditions/Postconditions. |
| **Abstract Data Types (AF / RI / `checkRep()`)** | `FleetDispatchGrid`, `VehicleState`, and `CityRoadGraph` document explicit Abstraction Functions, Representation Invariants, safety from rep exposure (defensive copies in/out), and runtime `checkRep()` assertions. |
| **Recursion & Backtracking** | `RecursiveDetourRouter` implements depth-first backtracking with branch-and-bound pruning, cycle avoidance, and a formal termination measure over `CityRoadGraph`. |
| **ANTLR 4 Grammar, AST & Error Recovery** | `FleetPolicy.g4` + `FleetPolicyAstBuilder` convert parse trees into a sealed immutable AST (`ConditionExpr` -> `ComparisonExpr`, `LogicalExpr`), while `FleetPolicyParserService` uses a custom `BaseErrorListener` for graceful `line:col` syntax error collection. |
| **Concurrency & Thread Safety** | `ConcurrentDispatchEngine` and `ZoneDispatchWorker` combine immutable messages, thread-confined evaluation locals, `BlockingQueue<DispatchTask>`, `ReentrantLock` / `ReentrantReadWriteLock` (`ConcurrentFleetRepository`), and atomic check-then-act commits (see `docs/CONCURRENCY_PROOF.md`). |
| **Testing (230 JUnit 5 Tests, `-ea`)** | 230 passing JUnit 5 tests with assertions enabled (`-ea` in Surefire): equivalence partitions, boundary values, rep-exposure checks, syntax error recovery, stress tests, and `CyclicBarrier` TOCTOU regression tests. |
| **Git Flow** | Feature branches (`feature/phase1-*`, `feature/phase2-*`, `feature/phase3-*`, `bugfix/grid-race-condition`) with atomic commits integrated cleanly into `develop`. |

---

## How to Run

### 1. Run the Full JUnit 5 Test Suite
From `java-core/`:
```powershell
mvn test
```
*(Runs all 230 tests across `model`, `adt`, `routing`, `dsl`, and `concurrency` with `-ea` enabled.)*

### 2. Start the Python MAPT FastAPI Server
From `MAPT/`:
```powershell
.\venv\Scripts\python.exe -m uvicorn ai_server:app --host 127.0.0.1 --port 8000
```
- Health check: `GET http://127.0.0.1:8000/health` -> `{"status": "ok", "engine": "MAPT-CPU"}`
- Dispatch inference: `POST http://127.0.0.1:8000/dispatch`

### 3. Run the Live Java Simulation
From `java-core/`:
```powershell
mvn compile exec:java "-Dexec.mainClass=com.stace.app.Main"
```
*(Or run `java -ea -cp "target\classes;<path-to-antlr4-runtime-4.13.2.jar>" com.stace.app.Main` after `mvn compile`.)*

### 4. Fault Tolerance Note
If the Python MAPT FastAPI server is stopped or unreachable, `MaptAiClient` times out cleanly after 2 seconds and automatically triggers `LOCAL_ROUTER_FALLBACK` using `RecursiveDetourRouter`, allowing `ConcurrentDispatchEngine` and `Main` to continue dispatching without interruption.

---

## Team & Contributors

- **`abdullahkhalid1a2b3c-wq`** — Phase 1 Immutable DTOs (`model`), Phase 2 ANTLR 4 `FleetPolicy` DSL (`dsl`), Phase 3 `ConcurrentDispatchEngine` & `DispatchTask`, Python MAPT FastAPI Bridge (`MAPT/ai_server.py`), `MaptAiClient`, and `Main` live simulation demo.
- **`Man2006-tech`** — Phase 1 `CityRoadGraph` & `RecursiveDetourRouter` (`routing`), Phase 2 `FleetDispatchGrid` & `VehicleState` ADTs (`adt`), `ConcurrentFleetRepository` & `ZoneDispatchWorker` actor/TOCTOU fix (`concurrency`), concurrency stress/regression tests, `docs/CONCURRENCY_PROOF.md`, `docs/BUG_FIX_LOG.md`, and UML architecture documentation (`docs/uml/`).
