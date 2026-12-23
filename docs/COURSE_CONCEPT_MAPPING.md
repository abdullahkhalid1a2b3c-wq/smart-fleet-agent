# SE314 Software Construction — Course Concept Mapping

This document maps every core **SE314 Software Construction** principle to its concrete implementation in `smart-fleet-agent`.

| Concept | Where It Lives | How It Is Applied |
| :--- | :--- | :--- |
| **Contracts (Pre/Postconditions)** | `com.stace.model`, `com.stace.adt` | Javadoc pre/postconditions; invalid inputs are rejected early |
| **Immutability & Rep Exposure** | `FleetTelemetry`, `PickupRequest`, `DispatchLog` | `private final` fields and defensive copying prevent aliasing |
| **ADT, AF, RI & `checkRep()`** | `VehicleState`, `FleetDispatchGrid` | Formal Abstraction Function, Representation Invariant, and assertions |
| **Recursion & Termination** | `RecursiveDetourRouter` | Recursive path search guarded against cycles via visited tracking |
| **Grammar, AST & Code as Data** | `FleetPolicy.g4`, `FleetPolicyAstBuilder`, `PolicyEvaluator` | Policies parsed into immutable AST nodes and evaluated over DTOs |
| **Error Recovery** | `FleetPolicyParserService`, `PolicyParseResult` | Syntax errors are collected and reported without crashing the engine |
| **Concurrency Model** | `ConcurrentDispatchEngine`, `ZoneDispatchWorker` | Shared-memory dispatch via `BlockingQueue`, fixed thread pool, and locks |
| **Verification & Testing** | `java-core/src/test/java/com/stace/` | JUnit 5 suites with Maven `-ea` assertions enabled |
