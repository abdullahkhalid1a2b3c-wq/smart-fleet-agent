
```markdown
# Smart Fleet Agent (`smart-fleet-agent`)

[![Course](https://img.shields.io/badge/Course-SE314%20Software%20Construction-blue)](#overview)
[![Language](https://img.shields.io/badge/Python-94.8%25-3776AB)](#repository-structure)
[![Language](https://img.shields.io/badge/Java-5.2%25-ED8B00)](#repository-structure)
[![Tooling](https://img.shields.io/badge/DSL%20Stack-ANTLR%204%20%2B%20JUnit%205-orange)](#little-language--domain-rules)

An intelligent fleet operations, pickup-delivery scheduling, and policy-rule platform combining the **[Multi-Agent Pointer Transformer (MAPT)](https://github.com/abdullahkhalid1a2b3c-wq/smart-fleet-agent/tree/main/MAPT#multi-agent-pointer-transformer)** engine (`MAPT/`), immutable Java domain DTOs with **ANTLR 4** and **JUnit 5** suites under `com.stace.model` (`java-core/`), and a **Fleet Rule Little Language (DSL)** for declarative operational constraints in **SE314 Software Construction**.

---

## Overview

In dynamic logistics—modeled as the **Multi-Vehicle Dynamic Pickup and Delivery Problem with Stochastic Requests (MVDPDPSR)**—requests arrive unpredictably over time with pickup stations, delivery stations, cargo volume, and profit, while vehicles have limited capacity and travel times across stations. Rather than waiting to batch requests into static rolling-horizon subproblems, treating decision-making as a step-by-step **Markov Decision Process (MDP)** lets the fleet respond immediately while respecting operational safety, battery, shift, and telemetry rules.

This repository brings together three layers:
1. **Multi-Agent Pointer Transformer (`MAPT/`)**: Sequence-to-sequence reinforcement learning with an Encoder (relation-aware attention across entities) and Autoregressive Decoder (with informative priors) for `MVDPDPSR` across uniform (`env_uniform.yaml`) and real-world (`DHRD` / `env_dhrd.yaml`) environments.
2. **Core Domain, DSL & Verification (`java-core/`)**: Maven-based Java module (`pom.xml`) scaffolded with **ANTLR 4** and **JUnit 5**, featuring immutable DTOs with Javadoc contracts and defensive copying (`src/main/java/com/stace/model/`), equivalence-partition test suites, and representation-exposure checks (`src/test/java/com/stace/model/`).
3. **Little Language / Fleet Rule DSL**: A domain-specific rule language with ANTLR 4 grammar/parsing, AST/rule representation, and telemetry evaluation over `com.stace.model` DTOs implementing **10+ fleet rules** for SE314 Assignment #2.

---

## System Architecture

### End-to-End Fleet & DSL Architecture

```text
+-------------------------------------------------------------------------------+
|                     Dynamic Requests & Vehicle Telemetry                    |
|  (pickup/delivery stations, cargo volume, battery_pct, speed_kmh, temp...)  |
+---------------------------------------+---------------------------------------+
                                        |
                                        v
+-------------------------------------------------------------------------------+
|                     Fleet Rule Little Language (java-core)                    |
|                                                                               |
|  [ FleetRule.g4 ] ---> [ ANTLR 4 Lexer/Parser ] ---> [ AST / Rule Model ]    |
|                                                               |               |
|                                                               v               |
|  [ com.stace.model Immutable DTOs ] --------------> [ Rule Evaluator Engine ] |
|    (Javadoc contracts + defensive copies)      (Emits holds, reroutes, alerts)|
+---------------------------------------+---------------------------------------+
                                        |
                    +-------------------+-------------------+
                    |                                       |
                    v                                       v
+---------------------------------------+  +------------------------------------+
|       MAPT Planning & RL Layer        |  |     java-core Verification Suite   |
|  - MAPT/train_mvdpdp.py               |  |  - java-core/pom.xml               |
|  - MAPT/config.py & MAPT/geohash.py   |  |    (JUnit 5 + ANTLR 4)             |
|  - MAPT/envs/mvdpdp/                  |  |  - java-core/src/main/java/        |
|    (env_uniform.yaml, env_dhrd.yaml)  |  |    com/stace/model/                |
|  - MAPT/algorithms, runner, utils     |  |  - java-core/src/test/java/        |
|                                       |  |    com/stace/model/                |
+---------------------------------------+  +------------------------------------+

```

### Rule & MDP Decision Pipeline

```text
  DSL Rule File + Immutable Telemetry DTO (com.stace.model)
          |
          v
  ANTLR 4 Lexer & Parser  (Tokenize & parse RULE ... WHEN ... THEN ...)
          |
          v
  AST / Domain Rule Objects  (Defensive copying & invariant-safe evaluation)
          |
          v
  Evaluate Rules Against Vehicle DTO State
          |
     +----+----+
     |         |
 [Matched]  [Unmatched]
     |         |
     |         +---> MAPT Encoder -> Decoder (MVDPDPSR Dispatch / Routing)
     |
     +-------------> Execute Rule Action (Hold, Reroute, Alert, Replan)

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

| Path | Layer | Role & Key Files |
| --- | --- | --- |
| `MAPT/train_mvdpdp.py` | MAPT Entrypoint | Training and evaluation runner for `MVDPDPSR` |
| `MAPT/config.py` | MAPT Configuration | CLI and experiment configuration parameters |
| `MAPT/geohash.py` | MAPT Spatial Indexing | Geohash spatial encoding and station/location utilities |
| `MAPT/envs/mvdpdp/` | MAPT Environments | Includes `env_uniform.yaml` and `env_dhrd.yaml` environment configs |
| `MAPT/algorithms/` | MAPT RL Algorithms | Multi-agent policy, attention encoder, and pointer decoder modules |
| `MAPT/runner/` | MAPT Rollout Execution | Episode rollout, environment stepping, and evaluation loops |
| `MAPT/utils/` | MAPT Helpers | Shared utilities for logging, buffers, and data processing |
| `java-core/pom.xml` | Maven Build Config | Configures Java build with **JUnit 5** and **ANTLR 4** |
| `java-core/src/main/java/com/stace/model/` | Immutable Domain Layer | Immutable DTOs with Javadoc contracts and defensive copying |
| `java-core/src/test/java/com/stace/model/` | JUnit 5 Test Suites | Equivalence partitioning and representation-exposure verification |
| `README.md` | Documentation | Architecture, MVDPDPSR context, DSL grammar, rule catalog, and commands |

---

## Little Language & Domain Rules

### Why a Little Language with ANTLR 4 & Immutable DTOs?

| Dimension | Imperative Code / Raw RL Rewards Alone | Fleet Rule Little Language (`java-core` + ANTLR 4) |
| --- | --- | --- |
| **Syntax & Validation** | Ad-hoc parsing or scattered `if/else` checks | Formal grammar with ANTLR 4 lexer/parser error handling |
| **Data Integrity** | Mutable state prone to unintended aliasing | Evaluates cleanly over immutable `com.stace.model` DTOs with defensive copies |
| **Verification** | Harder to isolate edge/boundary partitions | Deterministic JUnit 5 suites + equivalence partitions + rep-exposure checks |
| **Trade-off** | Minimal setup for tiny scripts | Upfront grammar/AST maintenance; avoid "language creep" |

### Grammar Specification (`FleetRule.g4`)

```antlr
grammar FleetRule;

program     : ruleDecl+ EOF ;
ruleDecl    : 'RULE' IDENT ':' 'WHEN' condition 'THEN' action ;
condition   : IDENT comparator literal ;
comparator  : '>' | '<' | '>=' | '<=' | '==' | '!=' ;
literal     : NUMBER | BOOL | STRING ;
action      : IDENT+ ;

BOOL        : 'true' | 'false' ;
IDENT       : [a-zA-Z_][a-zA-Z0-9_]* ;
NUMBER      : [0-9]+ ('.' [0-9]+)? ;
STRING      : '"' (~["\r\n])* '"' ;
WS          : [ \t\r\n]+ -> skip ;

```

### Catalog of 10+ Fleet Rules

| # | Rule Name | Condition (`WHEN`) | Action (`THEN`) | Operational Purpose |
| --- | --- | --- | --- | --- |
| 1 | `low_battery_reroute` | `battery_pct < 15` | `ROUTE_TO_CHARGER` | Sends low-charge vehicles toward charging before depletion |
| 2 | `critical_battery_hold` | `battery_pct < 5` | `HOLD_DISPATCH` | Blocks new pickup/delivery assignments when charge is critical |
| 3 | `high_speed_alert` | `speed_kmh > 95` | `LOG_OVERSPEED_WARNING` | Flags speed limit violations during transit |
| 4 | `overheat_stop` | `engine_temp_c > 105` | `TRIGGER_COOLDOWN_STOP` | Protects vehicle powertrain from thermal overload |
| 5 | `long_idle_alert` | `idle_mins > 20` | `FLAG_IDLE_WASTE` | Highlights excessive stationary waiting at stations/routes |
| 6 | `heavy_load_priority` | `load_kg > 1200` | `ASSIGN_HEAVY_ROUTE` | Respects cargo weight constraints across station links |
| 7 | `traffic_delay_replan` | `route_delay_mins > 30` | `REPLAN_MAPT_PATH` | Triggers re-evaluation/replanning during major delays |
| 8 | `tire_pressure_warn` | `min_tire_psi < 28` | `SCHEDULE_TIRE_CHECK` | Flags under-inflated tires for preventative maintenance |
| 9 | `gps_stale_alert` | `gps_lag_sec > 60` | `REQUEST_HEARTBEAT_PING` | Detects delayed or stale vehicle location updates |
| 10 | `shift_overtime_guard` | `shift_hours > 9` | `ROTATE_DRIVER` | Enforces driver shift duration limits before new dispatches |

---

## Quick Start & Verification

### 1. Clone the Repository

```bash
git clone [https://github.com/abdullahkhalid1a2b3c-wq/smart-fleet-agent.git](https://github.com/abdullahkhalid1a2b3c-wq/smart-fleet-agent.git)
cd smart-fleet-agent

```

### 2. Run Java Core Tests (`java-core` — Maven / ANTLR 4 / JUnit 5)

```bash
cd java-core
mvn test

```

### 3. MAPT Training & Evaluation (`MAPT` — `MVDPDPSR`)

```bash
cd ../MAPT
pip install -r requirements.txt

# Uniform environment training & evaluation
python train_mvdpdp.py --algorithm mapt --env_config_path envs/mvdpdp/env_uniform.yaml --num_episodes 16384 --n_rollout_threads 256 --mini_batch_size 256 --lr 0.0001 --eval_episodes 128
python train_mvdpdp.py --algorithm mapt --env_config_path envs/mvdpdp/env_uniform.yaml --num_episodes 16384 --n_rollout_threads 256 --mini_batch_size 256 --lr 0.0001 --eval_episodes 128 --only_eval

# DHRD dataset (place dataset under data/)
python train_mvdpdp.py --algorithm mapt --env_config_path envs/mvdpdp/env_dhrd.yaml --num_episodes 16384 --n_rollout_threads 256 --mini_batch_size 256 --lr 0.0001 --eval_episodes 128 --dataset=tw
python train_mvdpdp.py --algorithm mapt --env_config_path envs/mvdpdp/env_dhrd.yaml --num_episodes 16384 --n_rollout_threads 256 --mini_batch_size 256 --lr 0.0001 --eval_episodes 128 --dataset=tw --only_eval

```

---

## Contributors & Acknowledgements

* **Contributors:** [@abdullahkhalid1a2b3c-wq](https://github.com/abdullahkhalid1a2b3c-wq), [@Man2006-tech](https://github.com/Man2006-tech), @MZunurainTahir(https://github.com/MZunurainTahir)
* **Acknowledgements:** Built upon [MAT](https://github.com/PKU-MARL/Multi-Agent-Transformer) and the Multi-Agent Pointer Transformer (`MAPT`) framework for `MVDPDPSR` with the [DHRD](https://github.com/deliveryhero/dh-reco-dataset?tab=readme-ov-file) dataset option.

```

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
- **`MZunurainTahir` (Muhammad Zun U Rain Tahir — 527352)** — Graph routing ADTs, concurrent dispatch worker integration, rep invariants & Git/UML architecture documentation.
