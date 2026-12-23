# Formal ADT Specifications

## 1. `VehicleState` (`com.stace.adt.VehicleState`)
* **Abstraction Function (AF):** Represents a fleet vehicle identified by its ID, with its current battery percentage, load, operational status, and bounded telemetry history.
* **Representation Invariant (RI):**
  * Vehicle identifier is non-null and non-blank.
  * Battery percentage is finite and bounded within `[0, 100]`.
  * Numeric load/telemetry values are non-negative and non-`NaN`.
* **Safety from Rep Exposure:** All internal fields are `private`; mutable collections are never exposed directly and return immutable snapshots or defensive copies.
* **`checkRep()`:** Asserted at construction and after state-mutating operations under `-ea`.

## 2. `FleetDispatchGrid` (`com.stace.adt.FleetDispatchGrid`)
* **Abstraction Function (AF):** Represents the shared spatial dispatch state mapping active zones/vehicles to their latest assignments and logs.
* **Representation Invariant (RI):**
  * Internal zone/vehicle maps contain no null keys or null values.
  * Every recorded assignment references a valid, registered entity.
* **Thread Safety:** Access to shared state is guarded by explicit locks (`ReentrantLock` / `ReentrantReadWriteLock`) as documented in `docs/CONCURRENCY_PROOF.md`.
