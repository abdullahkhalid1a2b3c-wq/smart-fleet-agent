# UML Class Diagrams: Smart Fleet Agent (STACE)

Sources (PlantUML) are in `docs/uml/src/`. Rendered images (PNG and SVG) are in `docs/uml/images/`.
Open the SVG files to zoom into the wide diagrams.

## Master Architecture Overview

![Architecture Overview](images/00-architecture-overview.png)

## Diagram 1: Core Entities and ADTs (`com.stace.model`, `com.stace.adt`)

Immutable DTOs (`FleetTelemetry`, `PickupRequest`, `DispatchLog`) with `private final` fields, a defensive copy in the
constructor and unmodifiable views in the getters. The mutable ADTs (`FleetDispatchGrid`, `VehicleState`) carry AF, RI and `checkRep()`.

![Core Entities and ADTs](images/01-core-entities-adts.png)

## Diagram 2: Routing, Concurrency and AI Bridge (`com.stace.routing`, `com.stace.concurrency`, `MAPT`)

Polymorphism: `DispatchStrategy` is realised by `RouterDispatchStrategy` (recursive detour router) and `MaptDispatchStrategy`
(HTTP bridge to `ai_server.py`). `ZoneDispatchWorker` runs as a `Runnable` and guards its grid with a `ReentrantReadWriteLock`.

![Routing, Concurrency and AI Bridge](images/02-routing-concurrency-ai-bridge.png)

## Diagram 3: Command and Policy DSL Hierarchy (`com.stace.dsl`)

ANTLR-generated lexer, parser and visitor, the custom `FleetPolicyAstVisitor`, the AST (abstract `PolicyNode` hierarchy,
Composite pattern on `ConditionNode`) and the `PolicySyntaxErrorListener`.

![DSL Hierarchy](images/03-dsl-hierarchy.png)

## Bonus: End-to-End Dispatch Sequence

Telemetry ingestion, then DSL rule check, then Recursive Router or MAPT API call, then `FleetDispatchGrid` update.

![Dispatch Sequence](images/04-dispatch-sequence.png)
