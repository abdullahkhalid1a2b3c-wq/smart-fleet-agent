package com.stace.adt;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Mutable abstract data type representing one autonomous dispatch vehicle of
 * the smart fleet.
 *
 * <p>
 * A vehicle knows which zone it is in, how much battery it has left, how many
 * pickup requests it
 * can carry at once, and which pickup requests it is currently committed to.
 *
 * <p>
 * <b>Abstraction Function:</b><br>
 * AF(vehicleId, currentZone, batteryPercent, maxCapacity, assignedRequestIds) =
 * the autonomous
 * vehicle named {@code vehicleId}, currently located in the city zone
 * {@code currentZone}, with
 * {@code batteryPercent} percent of charge, able to serve at most
 * {@code maxCapacity} pickup requests
 * at the same time, and currently committed to the pickup requests listed in
 * {@code assignedRequestIds} (in the order they were assigned).
 *
 * <p>
 * <b>Representation Invariant:</b>
 * <ul>
 * <li>{@code vehicleId} and {@code currentZone} are non-null and
 * non-blank.</li>
 * <li>{@code 0.0 <= batteryPercent <= 100.0} (this also excludes NaN and
 * infinity).</li>
 * <li>{@code maxCapacity > 0}.</li>
 * <li>{@code assignedRequestIds} is non-null, contains no null or blank element
 * and no duplicate.</li>
 * <li>{@code assignedRequestIds.size() <= maxCapacity}.</li>
 * </ul>
 *
 * <p>
 * <b>Safety from Rep Exposure:</b>
 * <ul>
 * <li>All fields are {@code private}; {@code vehicleId} and {@code maxCapacity}
 * are also
 * {@code final}.</li>
 * <li>{@code String}, {@code double} and {@code int} fields are immutable
 * values, so returning or
 * accepting them cannot create aliasing.</li>
 * <li>The only mutable field, {@code assignedRequestIds}, is created inside
 * this class. The
 * constructor copies the caller's collection (defensive copy in), and
 * {@link #getAssignedRequestIds()} returns an unmodifiable snapshot made with
 * {@link List#copyOf(Collection)} (defensive copy out). The internal list is
 * never passed to or
 * received from a client.</li>
 * <li>{@link #copy()} builds a brand-new instance, so two vehicles never share
 * a list.</li>
 * </ul>
 *
 * <p>
 * <b>Exceptions policy:</b> {@link IllegalArgumentException} signals a
 * malformed argument (null,
 * blank, out of range). {@link IllegalStateException} signals that a
 * well-formed argument is not
 * allowed in the current state (vehicle full, request already assigned, not
 * enough battery).
 * A method that throws leaves the vehicle unchanged.
 *
 * <p>
 * This class is not thread-safe; callers must synchronise externally.
 */
public final class VehicleState {

    /** Lowest legal battery level in percent. */
    public static final double MIN_BATTERY_PERCENT = 0.0;

    /** Highest legal battery level in percent. */
    public static final double MAX_BATTERY_PERCENT = 100.0;

    private static final boolean ASSERTIONS_ENABLED = assertionsEnabled();

    private final String vehicleId;
    private String currentZone;
    private double batteryPercent;
    private final int maxCapacity;
    private final List<String> assignedRequestIds;

    /**
     * Creates a vehicle that carries no requests yet.
     *
     * <p>
     * <b>Preconditions:</b> {@code vehicleId} and {@code currentZone} are non-null
     * and non-blank;
     * {@code 0.0 <= batteryPercent <= 100.0}; {@code maxCapacity > 0}.
     *
     * <p>
     * <b>Postconditions:</b> a new vehicle with the given values and an empty
     * assignment list is
     * returned.
     *
     * @param vehicleId      unique vehicle identifier; must be non-null and
     *                       non-blank
     * @param currentZone    zone where the vehicle starts; must be non-null and
     *                       non-blank
     * @param batteryPercent initial charge in percent, from 0.0 to 100.0 inclusive
     * @param maxCapacity    maximum number of simultaneously assigned requests;
     *                       must be greater than 0
     * @throws IllegalArgumentException if any precondition is violated
     */
    public VehicleState(String vehicleId, String currentZone, double batteryPercent, int maxCapacity) {
        this(vehicleId, currentZone, batteryPercent, maxCapacity, List.of());
    }

    /**
     * Creates a vehicle that already carries some pickup requests.
     *
     * <p>
     * <b>Preconditions:</b> as for
     * {@link #VehicleState(String, String, double, int)}, and
     * {@code initialRequestIds} is non-null, has no null, blank or duplicate
     * element, and its size is
     * at most {@code maxCapacity}.
     *
     * <p>
     * <b>Postconditions:</b> a new vehicle is returned whose assignments are a
     * private copy of
     * {@code initialRequestIds}; later changes to the caller's collection do not
     * affect the vehicle.
     *
     * @param vehicleId         unique vehicle identifier; must be non-null and
     *                          non-blank
     * @param currentZone       zone where the vehicle starts; must be non-null and
     *                          non-blank
     * @param batteryPercent    initial charge in percent, from 0.0 to 100.0
     *                          inclusive
     * @param maxCapacity       maximum number of simultaneously assigned requests;
     *                          must be greater than 0
     * @param initialRequestIds IDs of requests the vehicle already carries
     * @throws IllegalArgumentException if any precondition is violated
     */
    public VehicleState(String vehicleId, String currentZone, double batteryPercent, int maxCapacity,
            Collection<String> initialRequestIds) {
        requireNonBlank(vehicleId, "vehicleId");
        requireNonBlank(currentZone, "currentZone");
        requireValidBattery(batteryPercent);
        if (maxCapacity <= 0) {
            throw new IllegalArgumentException("maxCapacity must be greater than 0, but was " + maxCapacity);
        }
        if (initialRequestIds == null) {
            throw new IllegalArgumentException("initialRequestIds must not be null.");
        }
        List<String> copy = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String id : initialRequestIds) {
            requireNonBlank(id, "request ID");
            if (!seen.add(id)) {
                throw new IllegalArgumentException("Duplicate request ID: " + id);
            }
            copy.add(id);
        }
        if (copy.size() > maxCapacity) {
            throw new IllegalArgumentException(
                    "Initial requests (" + copy.size() + ") exceed maxCapacity (" + maxCapacity + ").");
        }
        this.vehicleId = vehicleId;
        this.currentZone = currentZone;
        this.batteryPercent = batteryPercent;
        this.maxCapacity = maxCapacity;
        this.assignedRequestIds = copy;
        checkRep();
    }

    /**
     * Assigns a pickup request to this vehicle.
     *
     * <p>
     * <b>Preconditions:</b> {@code requestId} is non-null and non-blank; the
     * vehicle has spare
     * capacity; the request is not already assigned to this vehicle.
     *
     * <p>
     * <b>Postconditions:</b> {@code isAssigned(requestId)} is {@code true} and
     * {@code getAssignedCount()} has increased by exactly 1.
     *
     * @param requestId ID of the pickup request to take on
     * @throws IllegalArgumentException if {@code requestId} is null or blank
     * @throws IllegalStateException    if the vehicle is already at
     *                                  {@code maxCapacity} or the request
     *                                  is already assigned to it
     */
    public void assignRequest(String requestId) {
        checkRep();
        requireNonBlank(requestId, "request ID");
        if (assignedRequestIds.contains(requestId)) {
            throw new IllegalStateException("Request already assigned to vehicle " + vehicleId + ": " + requestId);
        }
        if (assignedRequestIds.size() >= maxCapacity) {
            throw new IllegalStateException(
                    "Vehicle " + vehicleId + " is full (capacity " + maxCapacity + ").");
        }
        assignedRequestIds.add(requestId);
        checkRep();
    }

    /**
     * Completes (removes) an assigned pickup request, freeing one unit of capacity.
     *
     * <p>
     * <b>Preconditions:</b> {@code requestId} is non-null, non-blank and currently
     * assigned to
     * this vehicle.
     *
     * <p>
     * <b>Postconditions:</b> {@code isAssigned(requestId)} is {@code false} and
     * {@code getAssignedCount()} has decreased by exactly 1.
     *
     * @param requestId ID of the request to complete
     * @throws IllegalArgumentException if {@code requestId} is null or blank
     * @throws IllegalStateException    if the request is not assigned to this
     *                                  vehicle
     */
    public void completeRequest(String requestId) {
        checkRep();
        requireNonBlank(requestId, "request ID");
        if (!assignedRequestIds.remove(requestId)) {
            throw new IllegalStateException("Request not assigned to vehicle " + vehicleId + ": " + requestId);
        }
        checkRep();
    }

    /**
     * Moves the vehicle to another zone. Moving to the zone the vehicle is already
     * in is allowed and
     * changes nothing.
     *
     * <p>
     * <b>Preconditions:</b> {@code newZone} is non-null and non-blank.
     *
     * <p>
     * <b>Postconditions:</b> {@code getCurrentZone().equals(newZone)}; all other
     * state is unchanged.
     *
     * @param newZone ID of the destination zone
     * @throws IllegalArgumentException if {@code newZone} is null or blank
     */
    public void moveTo(String newZone) {
        checkRep();
        requireNonBlank(newZone, "newZone");
        this.currentZone = newZone;
        checkRep();
    }

    /**
     * Drains the battery by the given amount (for example after driving).
     *
     * <p>
     * <b>Preconditions:</b> {@code percent} is a finite number {@code >= 0} and
     * does not exceed
     * the current battery level.
     *
     * <p>
     * <b>Postconditions:</b> the battery level has decreased by exactly
     * {@code percent} and is
     * still {@code >= 0.0}.
     *
     * @param percent amount of charge to remove, in percentage points
     * @throws IllegalArgumentException if {@code percent} is negative, NaN or
     *                                  infinite
     * @throws IllegalStateException    if {@code percent} is greater than the
     *                                  current battery level
     */
    public void drainBattery(double percent) {
        checkRep();
        requireValidAmount(percent);
        if (percent > batteryPercent) {
            throw new IllegalStateException(
                    "Cannot drain " + percent + "%: only " + batteryPercent + "% left.");
        }
        batteryPercent -= percent;
        checkRep();
    }

    /**
     * Recharges the battery by the given amount. The level never exceeds 100.0;
     * surplus charge is
     * discarded.
     *
     * <p>
     * <b>Preconditions:</b> {@code percent} is a finite number {@code >= 0}.
     *
     * <p>
     * <b>Postconditions:</b> the new level is
     * {@code min(100.0, oldLevel + percent)}.
     *
     * @param percent amount of charge to add, in percentage points
     * @throws IllegalArgumentException if {@code percent} is negative, NaN or
     *                                  infinite
     */
    public void rechargeBattery(double percent) {
        checkRep();
        requireValidAmount(percent);
        batteryPercent = Math.min(MAX_BATTERY_PERCENT, batteryPercent + percent);
        checkRep();
    }

    /**
     * Returns the vehicle identifier.
     *
     * <p>
     * <b>Preconditions:</b> none. <b>Postconditions:</b> the result is non-null and
     * non-blank.
     *
     * @return the vehicle ID
     */
    public String getVehicleId() {
        checkRep();
        String result = vehicleId;
        checkRep();
        return result;
    }

    /**
     * Returns the zone the vehicle is currently in.
     *
     * <p>
     * <b>Preconditions:</b> none. <b>Postconditions:</b> the result is non-null and
     * non-blank.
     *
     * @return the current zone ID
     */
    public String getCurrentZone() {
        checkRep();
        String result = currentZone;
        checkRep();
        return result;
    }

    /**
     * Returns the current battery level.
     *
     * <p>
     * <b>Preconditions:</b> none. <b>Postconditions:</b>
     * {@code 0.0 <= result <= 100.0}.
     *
     * @return the battery level in percent
     */
    public double getBatteryPercent() {
        checkRep();
        double result = batteryPercent;
        checkRep();
        return result;
    }

    /**
     * Returns the maximum number of requests this vehicle can carry at once.
     *
     * <p>
     * <b>Preconditions:</b> none. <b>Postconditions:</b> the result is greater than
     * 0.
     *
     * @return the capacity
     */
    public int getMaxCapacity() {
        checkRep();
        int result = maxCapacity;
        checkRep();
        return result;
    }

    /**
     * Returns an unmodifiable snapshot of the assigned request IDs, in assignment
     * order.
     *
     * <p>
     * <b>Preconditions:</b> none.
     *
     * <p>
     * <b>Postconditions:</b> the result is non-null; any attempt to modify it
     * throws
     * {@link UnsupportedOperationException}; it does not change when the vehicle
     * changes later, and
     * changes to the vehicle never leak into a list returned earlier (defensive
     * copy).
     *
     * @return an unmodifiable list of assigned request IDs
     */
    public List<String> getAssignedRequestIds() {
        checkRep();
        List<String> result = List.copyOf(assignedRequestIds);
        checkRep();
        return result;
    }

    /**
     * Returns how many requests are currently assigned.
     *
     * <p>
     * <b>Preconditions:</b> none. <b>Postconditions:</b>
     * {@code 0 <= result <= getMaxCapacity()}.
     *
     * @return the number of assigned requests
     */
    public int getAssignedCount() {
        checkRep();
        int result = assignedRequestIds.size();
        checkRep();
        return result;
    }

    /**
     * Returns how many more requests this vehicle can take on.
     *
     * <p>
     * <b>Preconditions:</b> none.
     * <b>Postconditions:</b>
     * {@code result == getMaxCapacity() - getAssignedCount()} and
     * {@code result >= 0}.
     *
     * @return the number of free capacity slots
     */
    public int getRemainingCapacity() {
        checkRep();
        int result = maxCapacity - assignedRequestIds.size();
        checkRep();
        return result;
    }

    /**
     * Tells whether the vehicle is carrying the given request.
     *
     * <p>
     * <b>Preconditions:</b> none ({@code null} is accepted). <b>Postconditions:</b>
     * the vehicle is
     * not modified.
     *
     * @param requestId the request ID to look for (may be null)
     * @return {@code true} if the request is assigned to this vehicle;
     *         {@code false} otherwise
     */
    public boolean isAssigned(String requestId) {
        checkRep();
        boolean result = requestId != null && assignedRequestIds.contains(requestId);
        checkRep();
        return result;
    }

    /**
     * Creates an independent copy of this vehicle.
     *
     * <p>
     * <b>Preconditions:</b> none.
     *
     * <p>
     * <b>Postconditions:</b> the result has the same field values and assignments
     * as this vehicle
     * but shares no mutable state with it: changing either vehicle afterwards does
     * not affect the
     * other.
     *
     * @return a new, independent {@code VehicleState}
     */
    public VehicleState copy() {
        checkRep();
        VehicleState result = new VehicleState(vehicleId, currentZone, batteryPercent, maxCapacity, assignedRequestIds);
        checkRep();
        return result;
    }

    /**
     * Returns a short human-readable description of this vehicle.
     *
     * <p>
     * <b>Preconditions:</b> none. <b>Postconditions:</b> the result is non-null.
     *
     * @return a string describing id, zone, battery, capacity and assignments
     */
    @Override
    public String toString() {
        checkRep();
        String result = "VehicleState{id='" + vehicleId + "', zone='" + currentZone + "', battery="
                + batteryPercent + ", capacity=" + maxCapacity + ", requests=" + assignedRequestIds + '}';
        checkRep();
        return result;
    }

    /**
     * Verifies the representation invariant using {@code assert} statements. Does
     * nothing when
     * assertions are disabled (run the JVM with {@code -ea}; Surefire is configured
     * to do so).
     */
    private void checkRep() {
        if (!ASSERTIONS_ENABLED) {
            return;
        }
        assert vehicleId != null && !vehicleId.isBlank() : "vehicleId must be non-blank";
        assert currentZone != null && !currentZone.isBlank() : "currentZone must be non-blank";
        assert batteryPercent >= MIN_BATTERY_PERCENT && batteryPercent <= MAX_BATTERY_PERCENT
                : "batteryPercent out of range: " + batteryPercent;
        assert maxCapacity > 0 : "maxCapacity must be > 0: " + maxCapacity;
        assert assignedRequestIds != null : "assignedRequestIds must not be null";
        assert assignedRequestIds.size() <= maxCapacity
                : "assigned requests (" + assignedRequestIds.size() + ") exceed capacity " + maxCapacity;
        Set<String> seen = new HashSet<>();
        for (String id : assignedRequestIds) {
            assert id != null && !id.isBlank() : "request ID must be non-blank";
            boolean isNew = seen.add(id);
            assert isNew : "duplicate request ID: " + id;
        }
    }

    private static boolean assertionsEnabled() {
        boolean enabled = false;
        assert enabled = true; // intentional side effect: only runs when assertions are enabled
        return enabled;
    }

    private static void requireNonBlank(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " must not be null or blank.");
        }
    }

    private static void requireValidBattery(double value) {
        if (Double.isNaN(value) || value < MIN_BATTERY_PERCENT || value > MAX_BATTERY_PERCENT) {
            throw new IllegalArgumentException(
                    "batteryPercent must be between 0.0 and 100.0, but was " + value);
        }
    }

    private static void requireValidAmount(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value) || value < 0.0) {
            throw new IllegalArgumentException("Amount must be a finite number >= 0, but was " + value);
        }
    }
}