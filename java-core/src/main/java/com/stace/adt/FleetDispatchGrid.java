package com.stace.adt;

import com.stace.model.PickupRequest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Mutable abstract data type representing the city-wide smart dispatch grid: the set of valid
 * zones, the fleet of registered vehicles, and the pickup requests that are still waiting for a
 * vehicle.
 *
 * <p><b>Abstraction Function:</b><br>
 * AF(zones, vehicles, pendingRequests) = a city dispatch grid whose valid zones are the elements of
 * {@code zones}; whose fleet consists of the vehicles in {@code vehicles}, each identified by its
 * vehicle ID and located in one of those zones; and whose unassigned pickup requests are the values
 * of {@code pendingRequests}, kept in submission order. A request that is carried by a vehicle is
 * recorded only inside that vehicle's assignments, never in {@code pendingRequests}.
 *
 * <p><b>Representation Invariant:</b>
 * <ul>
 *   <li>{@code zones}, {@code vehicles} and {@code pendingRequests} are non-null; there are no null
 *       keys and no null values; every zone ID is non-blank.</li>
 *   <li>Every key of {@code vehicles} equals the vehicle ID of its value.</li>
 *   <li>Every vehicle's {@code currentZone} is an element of {@code zones}.</li>
 *   <li>No request ID is assigned to more than one vehicle at the same time.</li>
 *   <li>Every key of {@code pendingRequests} equals the request ID of its value, and no pending
 *       request ID is assigned to any vehicle (a request is either pending or assigned, not
 *       both).</li>
 * </ul>
 *
 * <p><b>Safety from Rep Exposure:</b>
 * <ul>
 *   <li>All fields are {@code private final} and are created inside this class; no field is ever
 *       returned or stored from a parameter directly.</li>
 *   <li>Zone IDs are {@code String}s and {@link PickupRequest} is an immutable class, so sharing
 *       them is safe.</li>
 *   <li>{@link VehicleState} is mutable, so the grid stores its <em>own copy</em> of every vehicle
 *       passed to {@link #registerVehicle(VehicleState)} or {@link #updateVehicle(VehicleState)}
 *       (defensive copy in), and every query returns fresh copies made with
 *       {@link VehicleState#copy()} (defensive copy out). A client can therefore never reach, and
 *       never corrupt, the vehicles stored in the grid.</li>
 *   <li>Collections returned by queries are new, unmodifiable collections, not views of the
 *       internal maps and sets. Collections passed to the constructor are copied.</li>
 * </ul>
 *
 * <p><b>Exceptions policy:</b> {@link IllegalArgumentException} signals an invalid argument (null,
 * blank, unknown or unregistered identifier, duplicate registration, conflicting assignment).
 * {@link IllegalStateException} signals that a valid request is impossible because of the state of
 * a vehicle (for example it is full). A method that throws leaves the grid unchanged.
 *
 * <p>This class is not thread-safe. In the concurrent dispatcher it must be guarded by a lock (for
 * example a {@code ReentrantReadWriteLock} per zone worker).
 */
public final class FleetDispatchGrid {

    private static final boolean ASSERTIONS_ENABLED = assertionsEnabled();

    private final Set<String> zones = new LinkedHashSet<>();
    private final Map<String, VehicleState> vehicles = new LinkedHashMap<>();
    private final Map<String, PickupRequest> pendingRequests = new LinkedHashMap<>();

    /**
     * Creates an empty grid with no zones, vehicles or requests.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> the grid is empty.
     */
    public FleetDispatchGrid() {
        checkRep();
    }

    /**
     * Creates a grid that already knows the given zones.
     *
     * <p><b>Preconditions:</b> {@code initialZones} is non-null and contains no null or blank
     * element.
     *
     * <p><b>Postconditions:</b> the grid contains exactly the distinct given zones, no vehicles and
     * no requests. The grid keeps a private copy; later changes to {@code initialZones} do not
     * affect it.
     *
     * @param initialZones IDs of the valid zones
     * @throws IllegalArgumentException if {@code initialZones} is null or contains a null or blank ID
     */
    public FleetDispatchGrid(Collection<String> initialZones) {
        if (initialZones == null) {
            throw new IllegalArgumentException("initialZones must not be null.");
        }
        for (String zone : initialZones) {
            requireNonBlank(zone, "zone ID");
            zones.add(zone);
        }
        checkRep();
    }

    /**
     * Registers a zone as valid.
     *
     * <p><b>Preconditions:</b> {@code zoneId} is non-null and non-blank.
     *
     * <p><b>Postconditions:</b> {@code hasZone(zoneId)} is {@code true}. Registering a zone that
     * already exists changes nothing.
     *
     * @param zoneId ID of the zone to register
     * @return {@code true} if the zone was newly added, {@code false} if it already existed
     * @throws IllegalArgumentException if {@code zoneId} is null or blank
     */
    public boolean registerZone(String zoneId) {
        checkRep();
        requireNonBlank(zoneId, "zone ID");
        boolean added = zones.add(zoneId);
        checkRep();
        return added;
    }

    /**
     * Registers a vehicle in the fleet. The grid stores its own copy of the vehicle.
     *
     * <p><b>Preconditions:</b> {@code vehicle} is non-null; no vehicle with the same ID is
     * registered; the vehicle's current zone is registered; none of the requests the vehicle
     * already carries is pending or carried by another vehicle.
     *
     * <p><b>Postconditions:</b> {@code getVehicle(id)} returns a vehicle equal in value to the given
     * one. Later changes to the caller's {@code vehicle} object do not affect the grid.
     *
     * @param vehicle the vehicle to register
     * @throws IllegalArgumentException if {@code vehicle} is null, its ID is already registered, its
     *                                  zone is not registered, or one of its requests conflicts with
     *                                  a pending request or another vehicle
     */
    public void registerVehicle(VehicleState vehicle) {
        checkRep();
        if (vehicle == null) {
            throw new IllegalArgumentException("vehicle must not be null.");
        }
        String id = vehicle.getVehicleId();
        if (vehicles.containsKey(id)) {
            throw new IllegalArgumentException("Vehicle already registered: " + id);
        }
        requireRegisteredZone(vehicle.getCurrentZone());
        requireNoRequestConflicts(vehicle.getAssignedRequestIds(), null);
        vehicles.put(id, vehicle.copy());
        checkRep();
    }

    /**
     * Replaces the stored state of an already registered vehicle with a copy of the given state.
     * Requests that the stored vehicle carried but the new state does not contain are considered
     * finished and disappear from the grid.
     *
     * <p><b>Preconditions:</b> {@code vehicle} is non-null; a vehicle with the same ID is registered;
     * the new zone is registered; none of the requests in the new state is pending or carried by a
     * <em>different</em> vehicle.
     *
     * <p><b>Postconditions:</b> {@code getVehicle(id)} returns a vehicle equal in value to the given
     * one. The caller's object is not retained.
     *
     * @param vehicle the new state of the vehicle
     * @throws IllegalArgumentException if {@code vehicle} is null, its ID is unknown, its zone is not
     *                                  registered, or one of its requests conflicts
     */
    public void updateVehicle(VehicleState vehicle) {
        checkRep();
        if (vehicle == null) {
            throw new IllegalArgumentException("vehicle must not be null.");
        }
        String id = vehicle.getVehicleId();
        requireVehicle(id);
        requireRegisteredZone(vehicle.getCurrentZone());
        requireNoRequestConflicts(vehicle.getAssignedRequestIds(), id);
        vehicles.put(id, vehicle.copy());
        checkRep();
    }

    /**
     * Moves a registered vehicle to another registered zone.
     *
     * <p><b>Preconditions:</b> the vehicle is registered and the zone is registered.
     *
     * <p><b>Postconditions:</b> the vehicle's current zone is {@code zoneId}.
     *
     * @param vehicleId ID of the vehicle to move
     * @param zoneId    ID of the destination zone
     * @throws IllegalArgumentException if the vehicle is unknown or the zone is not registered
     */
    public void moveVehicle(String vehicleId, String zoneId) {
        checkRep();
        VehicleState vehicle = requireVehicle(vehicleId);
        requireRegisteredZone(zoneId);
        vehicle.moveTo(zoneId);
        checkRep();
    }

    /**
     * Submits a new pickup request to the pending queue.
     *
     * <p><b>Preconditions:</b> {@code request} is non-null and its ID is neither pending nor already
     * carried by a vehicle.
     *
     * <p><b>Postconditions:</b> the request is pending and appears last in
     * {@link #getPendingRequests()}.
     *
     * @param request the request to submit
     * @throws IllegalArgumentException if {@code request} is null or its ID is already known
     */
    public void submitRequest(PickupRequest request) {
        checkRep();
        if (request == null) {
            throw new IllegalArgumentException("request must not be null.");
        }
        String id = request.getRequestId();
        if (pendingRequests.containsKey(id) || findHolder(id) != null) {
            throw new IllegalArgumentException("Request ID already in use: " + id);
        }
        pendingRequests.put(id, request);
        checkRep();
    }

    /**
     * Dispatches a pending request to a vehicle. The operation is atomic: if it fails, the request
     * stays pending and the vehicle is unchanged.
     *
     * <p><b>Preconditions:</b> the request is currently pending; the vehicle is registered and has
     * spare capacity.
     *
     * <p><b>Postconditions:</b> the request is no longer pending and is assigned to exactly the given
     * vehicle.
     *
     * @param requestId ID of the pending request to dispatch
     * @param vehicleId ID of the vehicle that takes the request
     * @throws IllegalArgumentException if the request is not pending (unknown, or already
     *                                  dispatched) or the vehicle is not registered
     * @throws IllegalStateException    if the vehicle has no spare capacity
     */
    public void dispatchRequest(String requestId, String vehicleId) {
        checkRep();
        if (requestId == null || !pendingRequests.containsKey(requestId)) {
            throw new IllegalArgumentException("Request is not pending: " + requestId);
        }
        VehicleState vehicle = requireVehicle(vehicleId);
        vehicle.assignRequest(requestId); // throws IllegalStateException without changing anything
        pendingRequests.remove(requestId);
        checkRep();
    }

    /**
     * Marks an assigned request as completed, removing it from the vehicle that carried it and
     * freeing that vehicle's capacity.
     *
     * <p><b>Preconditions:</b> the request is currently assigned to some vehicle.
     *
     * <p><b>Postconditions:</b> the request is neither pending nor assigned any more.
     *
     * @param requestId ID of the request to complete
     * @throws IllegalArgumentException if the request is null, unknown, or still pending (not
     *                                  assigned to any vehicle)
     */
    public void completeRequest(String requestId) {
        checkRep();
        String holder = requestId == null ? null : findHolder(requestId);
        if (holder == null) {
            throw new IllegalArgumentException("Request is not assigned to any vehicle: " + requestId);
        }
        vehicles.get(holder).completeRequest(requestId);
        checkRep();
    }

    /**
     * Tells whether a zone is registered.
     *
     * <p><b>Preconditions:</b> none ({@code null} is accepted). <b>Postconditions:</b> the grid is
     * not modified.
     *
     * @param zoneId the zone ID to look up (may be null)
     * @return {@code true} if the zone is registered
     */
    public boolean hasZone(String zoneId) {
        checkRep();
        boolean result = zoneId != null && zones.contains(zoneId);
        checkRep();
        return result;
    }

    /**
     * Returns the registered zones in registration order.
     *
     * <p><b>Preconditions:</b> none.
     *
     * <p><b>Postconditions:</b> the result is a new unmodifiable set (a snapshot, not a view); later
     * changes to the grid do not alter it, and modifying it throws
     * {@link UnsupportedOperationException}.
     *
     * @return an unmodifiable snapshot of the zone IDs
     */
    public Set<String> getZones() {
        checkRep();
        Set<String> result = Collections.unmodifiableSet(new LinkedHashSet<>(zones));
        checkRep();
        return result;
    }

    /**
     * Tells whether a vehicle is registered.
     *
     * <p><b>Preconditions:</b> none ({@code null} is accepted). <b>Postconditions:</b> the grid is
     * not modified.
     *
     * @param vehicleId the vehicle ID to look up (may be null)
     * @return {@code true} if the vehicle is registered
     */
    public boolean hasVehicle(String vehicleId) {
        checkRep();
        boolean result = vehicleId != null && vehicles.containsKey(vehicleId);
        checkRep();
        return result;
    }

    /**
     * Returns an independent copy of a registered vehicle.
     *
     * <p><b>Preconditions:</b> none ({@code null} is accepted).
     *
     * <p><b>Postconditions:</b> if present, the vehicle is a copy: modifying it does not change the
     * grid.
     *
     * @param vehicleId the vehicle ID to look up (may be null)
     * @return a copy of the vehicle, or an empty {@link Optional} if it is not registered
     */
    public Optional<VehicleState> getVehicle(String vehicleId) {
        checkRep();
        VehicleState stored = vehicleId == null ? null : vehicles.get(vehicleId);
        Optional<VehicleState> result = stored == null ? Optional.empty() : Optional.of(stored.copy());
        checkRep();
        return result;
    }

    /**
     * Returns copies of all registered vehicles in registration order.
     *
     * <p><b>Preconditions:</b> none.
     *
     * <p><b>Postconditions:</b> the result is an unmodifiable list of independent copies; changing a
     * vehicle in it does not change the grid.
     *
     * @return an unmodifiable list of vehicle copies
     */
    public List<VehicleState> getVehicles() {
        checkRep();
        List<VehicleState> copies = new ArrayList<>();
        for (VehicleState vehicle : vehicles.values()) {
            copies.add(vehicle.copy());
        }
        List<VehicleState> result = Collections.unmodifiableList(copies);
        checkRep();
        return result;
    }

    /**
     * Returns copies of all vehicles currently located in a zone, in registration order.
     *
     * <p><b>Preconditions:</b> {@code zoneId} is a registered zone.
     *
     * <p><b>Postconditions:</b> the result is an unmodifiable list of independent copies; it is empty
     * if no vehicle is in the zone.
     *
     * @param zoneId the zone to query
     * @return an unmodifiable list of vehicle copies located in {@code zoneId}
     * @throws IllegalArgumentException if the zone is null, blank or not registered
     */
    public List<VehicleState> getVehiclesInZone(String zoneId) {
        checkRep();
        requireRegisteredZone(zoneId);
        List<VehicleState> copies = new ArrayList<>();
        for (VehicleState vehicle : vehicles.values()) {
            if (vehicle.getCurrentZone().equals(zoneId)) {
                copies.add(vehicle.copy());
            }
        }
        List<VehicleState> result = Collections.unmodifiableList(copies);
        checkRep();
        return result;
    }

    /**
     * Returns the pending requests in submission order.
     *
     * <p><b>Preconditions:</b> none.
     *
     * <p><b>Postconditions:</b> the result is an unmodifiable snapshot list. {@link PickupRequest} is
     * immutable, so sharing its instances is safe.
     *
     * @return an unmodifiable list of pending requests
     */
    public List<PickupRequest> getPendingRequests() {
        checkRep();
        List<PickupRequest> result = List.copyOf(pendingRequests.values());
        checkRep();
        return result;
    }

    /**
     * Returns the ID of the vehicle that carries a request.
     *
     * <p><b>Preconditions:</b> none ({@code null} is accepted). <b>Postconditions:</b> the grid is
     * not modified.
     *
     * @param requestId the request ID to look up (may be null)
     * @return the vehicle ID, or an empty {@link Optional} if the request is not assigned to a vehicle
     */
    public Optional<String> getVehicleHolding(String requestId) {
        checkRep();
        Optional<String> result = requestId == null ? Optional.empty() : Optional.ofNullable(findHolder(requestId));
        checkRep();
        return result;
    }

    /**
     * Returns the number of registered vehicles.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> {@code result >= 0}.
     *
     * @return the fleet size
     */
    public int getVehicleCount() {
        checkRep();
        int result = vehicles.size();
        checkRep();
        return result;
    }

    /**
     * Returns the number of pending requests.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> {@code result >= 0}.
     *
     * @return the number of requests waiting for a vehicle
     */
    public int getPendingCount() {
        checkRep();
        int result = pendingRequests.size();
        checkRep();
        return result;
    }

    // ------------------------------------------------------------------ private helpers

    private String findHolder(String requestId) {
        for (VehicleState vehicle : vehicles.values()) {
            if (vehicle.isAssigned(requestId)) {
                return vehicle.getVehicleId();
            }
        }
        return null;
    }

    private VehicleState requireVehicle(String vehicleId) {
        VehicleState vehicle = vehicleId == null ? null : vehicles.get(vehicleId);
        if (vehicle == null) {
            throw new IllegalArgumentException("Unknown vehicle: " + vehicleId);
        }
        return vehicle;
    }

    private void requireRegisteredZone(String zoneId) {
        if (zoneId == null || !zones.contains(zoneId)) {
            throw new IllegalArgumentException("Zone is not registered: " + zoneId);
        }
    }

    private void requireNoRequestConflicts(List<String> requestIds, String vehicleToIgnore) {
        for (String id : requestIds) {
            if (pendingRequests.containsKey(id)) {
                throw new IllegalArgumentException("Request is still pending: " + id);
            }
            String holder = findHolder(id);
            if (holder != null && !holder.equals(vehicleToIgnore)) {
                throw new IllegalArgumentException("Request already assigned to vehicle " + holder + ": " + id);
            }
        }
    }

    private static void requireNonBlank(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " must not be null or blank.");
        }
    }

    /**
     * Verifies the representation invariant using {@code assert} statements. Does nothing when
     * assertions are disabled (run the JVM with {@code -ea}; Surefire is configured to do so).
     */
    private void checkRep() {
        if (!ASSERTIONS_ENABLED) {
            return;
        }
        assert zones != null && vehicles != null && pendingRequests != null : "fields must not be null";
        for (String zone : zones) {
            assert zone != null && !zone.isBlank() : "zone IDs must be non-blank";
        }
        Set<String> assignedIds = new HashSet<>();
        for (Map.Entry<String, VehicleState> entry : vehicles.entrySet()) {
            assert entry.getKey() != null && entry.getValue() != null : "no null vehicle key or value";
            assert entry.getKey().equals(entry.getValue().getVehicleId())
                    : "vehicle key does not match vehicle ID: " + entry.getKey();
            assert zones.contains(entry.getValue().getCurrentZone())
                    : "vehicle " + entry.getKey() + " is in unregistered zone " + entry.getValue().getCurrentZone();
            for (String requestId : entry.getValue().getAssignedRequestIds()) {
                boolean isNew = assignedIds.add(requestId);
                assert isNew : "request assigned to several vehicles: " + requestId;
                assert !pendingRequests.containsKey(requestId)
                        : "request is both pending and assigned: " + requestId;
            }
        }
        for (Map.Entry<String, PickupRequest> entry : pendingRequests.entrySet()) {
            assert entry.getKey() != null && entry.getValue() != null : "no null request key or value";
            assert entry.getKey().equals(entry.getValue().getRequestId())
                    : "request key does not match request ID: " + entry.getKey();
        }
    }

    private static boolean assertionsEnabled() {
        boolean enabled = false;
        assert enabled = true; // intentional side effect: only runs when assertions are enabled
        return enabled;
    }
}
