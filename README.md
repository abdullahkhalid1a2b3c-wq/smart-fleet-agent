# STACE - Smart Fleet Agent

[![Live Demo](https://img.shields.io/badge/Live%20Demo-Vercel-000000?logo=vercel&logoColor=white)](https://smart-fleet-agent.vercel.app)

> **Live Demo:** https://smart-fleet-agent.vercel.app
> Runs directly in the browser via `LOCAL_ROUTER_FALLBACK` (interactive road graph, DSL syntax validation and presets, concurrent batch simulation, and `DispatchLog` with `checkRep()` checks). When connected to the FastAPI backend (`MAPT/ai_server.py`), pass its URL via the `?api=` query parameter to switch to `MAPT-CPU Online`.

### Repository Highlights
- **`demo-ui/`** - Standalone mission-control web UI deployed on Vercel from the `develop` branch.
- **`MAPT/`** - Python FastAPI backend (`MAPT/ai_server.py`, port `8000`, `/health` check) containerized via the root `Dockerfile` and `requirements.txt`.
- **`java-core/`** - Core fleet agent logic and ADTs (**230/230 JUnit 5 tests** passing locally via `mvn test`).
- **`docs/` & `policies/`** - UML/architecture docs and project policies.

---
![Java Core CI](https://github.com/abdullahkhalid1a2b3c-wq/smart-fleet-agent/actions/workflows/java-ci.yml/badge.svg)
# STACE Smart Fleet Agent (`smart-fleet-agent`)

An autonomous fleet operations and pickup-delivery dispatch simulation built for **SE314 Software Construction**. It combines a **Java 17** core (immutable DTOs, formal ADTs, recursive detour routing, an ANTLR 4 policy DSL, and a multi-threaded dispatch engine) with a **Python FastAPI** bridge to the Multi-Agent Pointer Transformer (**MAPT**) reinforcement learning layer.

---

## System Architecture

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
│   ├── ai_server.py                          # Lightweight FastAPI bridge (GET /health, POST /dispatch)
│   ├── train_mvdpdp.py                       # MVDPDPSR training & evaluation runner
│   ├── config.py                             # CLI and experiment configuration
│   ├── geohash.py                            # Spatial encoding utilities
│   ├── envs/mvdpdp/                          # env_uniform.yaml & env_dhrd.yaml
│   ├── algorithms/                           # Attention encoder & pointer decoder modules
│   ├── runner/                               # Rollout execution & evaluation loops
│   └── utils/                                # Shared logging and buffer helpers
└── java-core/
    ├── pom.xml                               # Maven 3 + Java 17 + ANTLR 4.13.2 + JUnit 5 (-ea enabled)
    └── src/
        ├── main/
        │   ├── antlr4/com/stace/dsl/
        │   │   └── FleetPolicy.g4            # ANTLR 4 grammar for fleet dispatch rules
        │   └── java/com/stace/
        │       ├── model/                    # Immutable DTOs (DispatchLog, FleetTelemetry, PickupRequest)
        │       ├── adt/                      # Formal ADTs (FleetDispatchGrid, VehicleState)
        │       ├── routing/                  # CityRoadGraph & RecursiveDetourRouter
        │       ├── dsl/                      # Immutable AST, visitor, parser & evaluator
        │       ├── concurrency/              # Multi-threaded dispatch & synchronization
        │       └── app/                      # MaptAiClient & Main demo runner
        └── test/java/com/stace/
            ├── model/                        # DTO, boundary, and rep-exposure tests
            ├── adt/                          # ADT invariant tests
            ├── routing/                      # Graph & recursive detour tests
            └── dsl/                          # Policy parser & evaluator tests

```

---

## SE314 Software Construction Concepts

| Concept | Where It Lives | How It Is Applied |
| --- | --- | --- |
| **Contracts** | `com.stace.model`, `com.stace.adt` | Javadoc pre/postconditions; invalid inputs rejected early |
| **Immutability & Rep Exposure** | `FleetTelemetry`, `PickupRequest`, `DispatchLog` | `private final` fields and defensive copying prevent aliasing |
| **ADT, AF, RI & `checkRep()`** | `VehicleState`, `FleetDispatchGrid` | Formal Abstraction Function, Representation Invariant, and assertions |
| **Recursion & Termination** | `RecursiveDetourRouter` | Recursive path search guarded against cycles |
| **Grammar, AST & Code as Data** | `FleetPolicy.g4`, `FleetPolicyAstBuilder`, `PolicyEvaluator` | Policies parsed into immutable ASTs and evaluated over DTOs |
| **Error Recovery** | `FleetPolicyParserService`, `PolicyParseResult` | Syntax errors are collected and reported without crashing the engine |
| **Concurrency Model** | `ConcurrentDispatchEngine`, `ZoneDispatchWorker` | Shared-memory dispatch via `BlockingQueue`, fixed thread pool, and locks |
| **Verification** | `java-core/src/test/java/com/stace/` | JUnit 5 suites with Maven `-ea` assertions enabled |

---

## Fleet Policy Catalog (10+ Rules)

| # | Rule Name | Condition (`WHEN`) | Action (`THEN`) | Operational Purpose |
| --- | --- | --- | --- | --- |
| 1 | `low_battery_reroute` | `battery_pct < 15` | `ROUTE_TO_CHARGER` | Sends low-charge vehicles toward charging before depletion |
| 2 | `critical_battery_hold` | `battery_pct < 5` | `HOLD_DISPATCH` | Blocks new assignments when charge is critical |
| 3 | `high_speed_alert` | `speed_kmh > 95` | `LOG_OVERSPEED_WARNING` | Flags speed limit violations during transit |
| 4 | `overheat_stop` | `engine_temp_c > 105` | `TRIGGER_COOLDOWN_STOP` | Protects powertrain from thermal overload |
| 5 | `long_idle_alert` | `idle_mins > 20` | `FLAG_IDLE_WASTE` | Highlights excessive stationary waiting |
| 6 | `heavy_load_priority` | `load_kg > 1200` | `ASSIGN_HEAVY_ROUTE` | Respects cargo weight constraints across links |
| 7 | `traffic_delay_replan` | `route_delay_mins > 30` | `REPLAN_MAPT_PATH` | Triggers replanning during major delays |
| 8 | `tire_pressure_warn` | `min_tire_psi < 28` | `SCHEDULE_TIRE_CHECK` | Flags under-inflated tires for maintenance |
| 9 | `gps_stale_alert` | `gps_lag_sec > 60` | `REQUEST_HEARTBEAT_PING` | Detects delayed or stale location updates |
| 10 | `shift_overtime_guard` | `shift_hours > 9` | `ROTATE_DRIVER` | Enforces driver shift duration limits |

---

## Quick Start & Verification

### 1. Clone the Repository

```bash
git clone [https://github.com/abdullahkhalid1a2b3c-wq/smart-fleet-agent.git](https://github.com/abdullahkhalid1a2b3c-wq/smart-fleet-agent.git)
cd smart-fleet-agent

```

### 2. Run Java Core Tests (Java 17 + Maven + ANTLR 4 + JUnit 5)

```bash
cd java-core
mvn test

```

### 3. Run the MAPT FastAPI Bridge (Optional)

```bash
cd ../MAPT
pip install -r requirements.txt
uvicorn ai_server:app --port 8000

```

*(If the server is offline, `MaptAiClient` times out after 2 seconds and falls back cleanly to `RecursiveDetourRouter`.)*

### 4. MAPT Training & Evaluation

```bash
cd ../MAPT
# Uniform environment
python train_mvdpdp.py --algorithm mapt --env_config_path envs/mvdpdp/env_uniform.yaml --num_episodes 16384 --n_rollout_threads 256 --mini_batch_size 256 --lr 0.0001 --eval_episodes 128

# Evaluation only
python train_mvdpdp.py --algorithm mapt --env_config_path envs/mvdpdp/env_uniform.yaml --num_episodes 16384 --n_rollout_threads 256 --mini_batch_size 256 --lr 0.0001 --eval_episodes 128 --only_eval

```

---

## Documentation

* `docs/CONCURRENCY_PROOF.md` — Thread-safety arguments and synchronization design
* `docs/BUG_FIX_LOG.md` — Defect localization and fixes
* `docs/uml/` — PlantUML sources and class diagrams

---

## Contributors & Acknowledgements

* **Contributors:** [@abdullahkhalid1a2b3c-wq](https://github.com/abdullahkhalid1a2b3c-wq), [@Man2006-tech](https://github.com/Man2006-tech), [@MZunurainTahir](https://github.com/MZunurainTahir) *(Error recovery, stress testing, rep-exposure tests, ADT specs & SE314 docs)*
* **Acknowledgements:** Built upon MAT and the Multi-Agent Pointer Transformer (MAPT) framework for MVDPDPSR with the DHRD dataset option.

```

```
