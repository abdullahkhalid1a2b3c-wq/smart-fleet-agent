package com.stace.concurrency;

import com.stace.adt.FleetDispatchGrid;
import com.stace.adt.VehicleState;
import com.stace.model.FleetTelemetry;
import com.stace.model.PickupRequest;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

/**
 * Thread-safe facade over one shared {@link FleetDispatchGrid}.
 *
 * <p>The grid is <b>not</b> thread-safe. This class is the only holder of a reference to it, and it
 * guards every access with a single {@link ReentrantReadWriteLock}:
 * <ul>
 *   <li>all queries take the <em>read</em> lock and return copies or immutable snapshots;</li>
 *   <li>all mutations take the <em>write</em> lock.</li>
 * </ul>
 * Every public method is one critical section, so each operation is atomic and linearizable.
 * Compound "check-then-act" logic (for example "dispatch if still pending and the vehicle still has
 * room") is performed <em>inside</em> one write-lock section, never as a check under one lock
 * acquisition followed by an act under another. That split is the TOCTOU bug fixed in the
 * {@code bugfix/grid-race-condition} sprint (see {@code docs/BUG_FIX_LOG.md}).
 *
 * <p><b>Lock discipline (see {@code docs/CONCURRENCY_PROOF.md}):</b>
 * <ul>
 *   <li>There is exactly one lock in this class; no method acquires it twice or tries to upgrade a
 *       read lock to a write lock (which would self-deadlock).</li>
 *   <li>No method calls code that can block or perform I/O while holding the lock. The only
 *       client code run under the lock is the {@code mutator} of
 *       {@link #updateVehicle(String, Consumer)}, which must be short and non-blocking.</li>
 * </ul>
 *
 * <p><b>Safety from rep exposure:</b> the grid and the lock are {@code private final}; neither
 * escapes. {@link VehicleState} objects leave only as independent copies, and {@link PickupRequest}
 * is immutable.
 */
public final class ConcurrentFleetRepository {

    private final FleetDispatchGrid grid;           // guarded by lock
    private final ReentrantReadWriteLock lock;

    /**
     * Creates a repository with a non-fair lock.
     *
     * <p><b>Preconditions:</b> {@code zones} is non-null with no null or blank element.
     * <b>Postconditions:</b> an empty repository knowing exactly those zones.
     *
     * @param zones the valid zone IDs
     * @throws IllegalArgumentException if {@code zones} is null or contains a null or blank ID
     */
    public ConcurrentFleetRepository(Collection<String> zones) {
        this(zones, false);
    }

    /**
     * Creates a repository.
     *
     * <p><b>Preconditions:</b> as for {@link #ConcurrentFleetRepository(Collection)}.
     * <b>Postconditions:</b> an empty repository; with {@code fair == true} waiting threads acquire
     * the lock roughly in arrival order (no writer starvation, lower throughput).
     *
     * @param zones the valid zone IDs
     * @param fair  whether the lock uses a fair ordering policy
     * @throws IllegalArgumentException if {@code zones} is null or contains a null or blank ID
     */
    public ConcurrentFleetRepository(Collection<String> zones, boolean fair) {
        this.grid = new FleetDispatchGrid(zones);
        this.lock = new ReentrantReadWriteLock(fair);
    }

    // ------------------------------------------------------------------ mutations (write lock)

    /**
     * Registers a zone (idempotent).
     *
     * <p><b>Preconditions:</b> {@code zoneId} is non-blank. <b>Postconditions:</b> the zone exists.
     *
     * @param zoneId the zone ID
     * @return {@code true} if newly added
     * @throws IllegalArgumentException if {@code zoneId} is null or blank
     */
    public boolean registerZone(String zoneId) {
        lock.writeLock().lock();
        try {
            return grid.registerZone(zoneId);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Registers a vehicle; the repository stores its own copy.
     *
     * <p><b>Preconditions and postconditions:</b> as for {@link FleetDispatchGrid#registerVehicle}.
     *
     * @param vehicle the vehicle to register
     * @throws IllegalArgumentException if the grid rejects the vehicle
     */
    public void registerVehicle(VehicleState vehicle) {
        lock.writeLock().lock();
        try {
            grid.registerVehicle(vehicle);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Adds a pickup request to the pending queue.
     *
     * <p><b>Preconditions and postconditions:</b> as for {@link FleetDispatchGrid#submitRequest}.
     *
     * @param request the request
     * @throws IllegalArgumentException if null or its ID is already known
     */
    public void submitRequest(PickupRequest request) {
        lock.writeLock().lock();
        try {
            grid.submitRequest(request);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Atomically validates and performs a dispatch: the request is moved from pending to the vehicle
     * <em>only if</em>, at this very moment, it is still pending and the vehicle still has spare
     * capacity. The check and the act happen in one write-lock section, so two threads can never
     * both succeed for the same request, and a vehicle can never be over-filled.
     *
     * <p>A {@code false} result means the caller lost a race (its decision was based on a stale
     * snapshot); nothing was changed and the caller may retry with a fresh snapshot.
     *
     * <p><b>Preconditions:</b> both IDs are non-blank and {@code vehicleId} is a registered vehicle.
     *
     * <p><b>Postconditions:</b> if {@code true} is returned, the request is assigned to exactly the
     * given vehicle and is no longer pending; otherwise the repository is unchanged.
     *
     * @param requestId ID of the request to dispatch
     * @param vehicleId ID of the vehicle chosen for it
     * @return {@code true} if dispatched; {@code false} if the request is no longer pending or the
     *         vehicle has no spare capacity any more
     * @throws IllegalArgumentException if an ID is null or blank, or the vehicle is unknown
     */
    public boolean commitDispatch(String requestId, String vehicleId) {
        requireNonBlank(requestId, "requestId");
        requireNonBlank(vehicleId, "vehicleId");
        lock.writeLock().lock();
        try {
            if (!grid.hasVehicle(vehicleId)) {
                throw new IllegalArgumentException("Unknown vehicle: " + vehicleId);
            }
            try {
                grid.dispatchRequest(requestId, vehicleId); // atomic and validating inside the lock
                return true;
            } catch (IllegalArgumentException | IllegalStateException lostRace) {
                // With valid IDs and a known vehicle, the grid only throws when the request is no
                // longer pending or the vehicle is full - exactly the "lost the race" outcomes.
                return false;
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Atomically completes an assigned request, freeing capacity.
     *
     * <p><b>Preconditions:</b> {@code requestId} is non-blank.
     * <b>Postconditions:</b> if {@code true} is returned, the request is no longer assigned to any
     * vehicle. Of several threads completing the same request, exactly one gets {@code true}.
     *
     * @param requestId ID of the request to complete
     * @return {@code true} if it was assigned and is now completed; {@code false} if it was not
     *         assigned (unknown, still pending, or completed by another thread)
     * @throws IllegalArgumentException if {@code requestId} is null or blank
     */
    public boolean completeRequest(String requestId) {
        requireNonBlank(requestId, "requestId");
        lock.writeLock().lock();
        try {
            try {
                grid.completeRequest(requestId);
                return true;
            } catch (IllegalArgumentException notAssigned) {
                return false;
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Atomically applies a telemetry reading: the vehicle is placed in {@code zoneId} and its
     * battery level is set to the reported value, as one indivisible update that keeps its
     * assignments.
     *
     * <p><b>Preconditions:</b> {@code zoneId} is a registered zone; {@code telemetry} is non-null
     * and its vehicle is registered. <b>Postconditions:</b> the vehicle is in {@code zoneId} with
     * (up to floating-point rounding) the reported battery level; its assigned requests are
     * unchanged.
     *
     * @param zoneId    the zone that reported the vehicle
     * @param telemetry the immutable reading
     * @throws IllegalArgumentException if an argument is null/blank, the vehicle is unknown, or the
     *                                  zone is not registered
     */
    public void applyTelemetry(String zoneId, FleetTelemetry telemetry) {
        requireNonBlank(zoneId, "zoneId");
        if (telemetry == null) {
            throw new IllegalArgumentException("telemetry must not be null.");
        }
        updateVehicle(telemetry.getVehicleId(), vehicle -> {
            vehicle.moveTo(zoneId);
            double current = vehicle.getBatteryPercent();
            double target = telemetry.getBatteryPercent();
            if (target > current) {
                vehicle.rechargeBattery(target - current);
            } else if (target < current) {
                vehicle.drainBattery(current - target);
            }
        });
    }

    /**
     * Atomic read-modify-write of one vehicle. A private copy of the stored vehicle is passed to
     * {@code mutator} and the modified copy is stored back, all inside one write-lock section, so
     * concurrent updates can never be lost.
     *
     * <p><b>Preconditions:</b> the vehicle is registered; {@code mutator} is non-null, short,
     * non-blocking, acquires no other lock and does not call back into this repository.
     *
     * <p><b>Postconditions:</b> the stored vehicle equals the mutated copy. If {@code mutator} or
     * the grid throws, the stored vehicle is unchanged.
     *
     * @param vehicleId ID of the vehicle to update
     * @param mutator   modification applied to the private copy
     * @throws IllegalArgumentException if an argument is null/blank, the vehicle is unknown, or the
     *                                  resulting state is rejected by the grid
     */
    public void updateVehicle(String vehicleId, Consumer<VehicleState> mutator) {
        requireNonBlank(vehicleId, "vehicleId");
        if (mutator == null) {
            throw new IllegalArgumentException("mutator must not be null.");
        }
        lock.writeLock().lock();
        try {
            VehicleState copy = grid.getVehicle(vehicleId)
                    .orElseThrow(() -> new IllegalArgumentException("Unknown vehicle: " + vehicleId));
            mutator.accept(copy);
            grid.updateVehicle(copy);
        } finally {
            lock.writeLock().unlock();
        }
    }

    // ------------------------------------------------------------------ queries (read lock)

    /**
     * Returns a consistent snapshot of all vehicles (all copies are taken under one read lock, so
     * no request appears on two vehicles in the result).
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> unmodifiable list of independent copies.
     *
     * @return snapshot of the fleet
     */
    public List<VehicleState> getVehicles() {
        lock.readLock().lock();
        try {
            return grid.getVehicles();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Returns a snapshot of the vehicles currently in a zone.
     *
     * <p><b>Preconditions:</b> {@code zoneId} is registered. <b>Postconditions:</b> unmodifiable
     * list of independent copies.
     *
     * @param zoneId the zone
     * @return snapshot of that zone's vehicles
     * @throws IllegalArgumentException if the zone is not registered
     */
    public List<VehicleState> getVehiclesInZone(String zoneId) {
        lock.readLock().lock();
        try {
            return grid.getVehiclesInZone(zoneId);
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Returns a copy of one vehicle.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> independent copy, if present.
     *
     * @param vehicleId the vehicle ID (may be null)
     * @return the vehicle copy, or empty if unknown
     */
    public Optional<VehicleState> getVehicle(String vehicleId) {
        lock.readLock().lock();
        try {
            return grid.getVehicle(vehicleId);
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Returns a snapshot of the pending requests in submission order.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> unmodifiable list of immutable requests.
     *
     * @return snapshot of the pending queue
     */
    public List<PickupRequest> getPendingRequests() {
        lock.readLock().lock();
        try {
            return grid.getPendingRequests();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Returns the vehicle carrying a request.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> read-only.
     *
     * @param requestId the request ID (may be null)
     * @return the carrying vehicle's ID, or empty if the request is not assigned
     */
    public Optional<String> getVehicleHolding(String requestId) {
        lock.readLock().lock();
        try {
            return grid.getVehicleHolding(requestId);
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Returns a snapshot of the registered zones.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> unmodifiable set.
     *
     * @return the zone IDs
     */
    public Set<String> getZones() {
        lock.readLock().lock();
        try {
            return grid.getZones();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Returns the number of registered vehicles.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> {@code result >= 0}.
     *
     * @return fleet size
     */
    public int getVehicleCount() {
        lock.readLock().lock();
        try {
            return grid.getVehicleCount();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Returns the number of pending requests.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> {@code result >= 0}.
     *
     * @return pending count
     */
    public int getPendingCount() {
        lock.readLock().lock();
        try {
            return grid.getPendingCount();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Tells whether the calling thread currently holds this repository's lock (read or write).
     * Used by tests to prove that slow strategy/I-O code runs without the lock.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> read-only; no lock is acquired.
     *
     * @return {@code true} if the current thread holds the read or the write lock
     */
    public boolean isLockHeldByCurrentThread() {
        return lock.isWriteLockedByCurrentThread() || lock.getReadHoldCount() > 0;
    }

    private static void requireNonBlank(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " must not be null or blank.");
        }
    }
}
