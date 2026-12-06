package com.stace.adt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Whitebox tests for {@link VehicleState}.
 *
 * <p>Equivalence partitions: battery in [0, 100] (valid) vs. below 0, above 100, NaN, infinite
 * (invalid); capacity {@code > 0} (valid) vs. {@code <= 0}; assigned count 0, 1..capacity-1,
 * capacity (valid boundary) and capacity+1 (overflow); IDs non-blank (valid) vs. null, empty, blank.
 *
 * <p>Boundary values: battery 0.0 / 100.0 / just outside; capacity 1 / 0; count == capacity.
 */
class VehicleStateTest {

    private static final double DELTA = 1e-9;

    private VehicleState vehicle;

    @BeforeEach
    void setUp() {
        vehicle = new VehicleState("V1", "ZONE_A", 80.0, 2);
    }

    // ---------------------------------------------------------------- construction

    @Test
    @DisplayName("Constructor stores all values and starts with no assignments")
    void constructorStoresValues() {
        assertEquals("V1", vehicle.getVehicleId());
        assertEquals("ZONE_A", vehicle.getCurrentZone());
        assertEquals(80.0, vehicle.getBatteryPercent(), DELTA);
        assertEquals(2, vehicle.getMaxCapacity());
        assertTrue(vehicle.getAssignedRequestIds().isEmpty());
        assertEquals(0, vehicle.getAssignedCount());
        assertEquals(2, vehicle.getRemainingCapacity());
    }

    @ParameterizedTest(name = "vehicleId [{0}] is rejected")
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void constructorRejectsBlankVehicleId(String id) {
        assertThrows(IllegalArgumentException.class, () -> new VehicleState(id, "ZONE_A", 50.0, 1));
    }

    @ParameterizedTest(name = "zone [{0}] is rejected")
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void constructorRejectsBlankZone(String zone) {
        assertThrows(IllegalArgumentException.class, () -> new VehicleState("V1", zone, 50.0, 1));
    }

    @ParameterizedTest(name = "battery {0} is rejected")
    @ValueSource(doubles = {-0.0001, -1.0, 100.0001, 150.0, Double.NaN,
        Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void constructorRejectsInvalidBattery(double battery) {
        assertThrows(IllegalArgumentException.class, () -> new VehicleState("V1", "ZONE_A", battery, 1));
    }

    @ParameterizedTest(name = "battery {0} is accepted (boundary)")
    @ValueSource(doubles = {0.0, 0.0001, 50.0, 99.9999, 100.0})
    void constructorAcceptsBoundaryBattery(double battery) {
        assertEquals(battery, new VehicleState("V1", "ZONE_A", battery, 1).getBatteryPercent(), DELTA);
    }

    @ParameterizedTest(name = "capacity {0} is rejected")
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void constructorRejectsNonPositiveCapacity(int capacity) {
        assertThrows(IllegalArgumentException.class, () -> new VehicleState("V1", "ZONE_A", 50.0, capacity));
    }

    @Test
    @DisplayName("Boundary: capacity 1 is the smallest accepted capacity")
    void constructorAcceptsCapacityOne() {
        assertEquals(1, new VehicleState("V1", "ZONE_A", 50.0, 1).getMaxCapacity());
    }

    @Test
    @DisplayName("Constructor with initial requests: valid, exactly at capacity")
    void constructorWithInitialRequests() {
        VehicleState v = new VehicleState("V1", "ZONE_A", 50.0, 2, List.of("R1", "R2"));

        assertEquals(List.of("R1", "R2"), v.getAssignedRequestIds());
        assertEquals(0, v.getRemainingCapacity());
    }

    @Test
    @DisplayName("Constructor with initial requests rejects overflow, duplicates, null/blank IDs, null list")
    void constructorRejectsInvalidInitialRequests() {
        assertThrows(IllegalArgumentException.class,
                () -> new VehicleState("V1", "ZONE_A", 50.0, 1, List.of("R1", "R2")));
        assertThrows(IllegalArgumentException.class,
                () -> new VehicleState("V1", "ZONE_A", 50.0, 3, List.of("R1", "R1")));
        assertThrows(IllegalArgumentException.class,
                () -> new VehicleState("V1", "ZONE_A", 50.0, 3, Arrays.asList("R1", null)));
        assertThrows(IllegalArgumentException.class,
                () -> new VehicleState("V1", "ZONE_A", 50.0, 3, List.of("R1", " ")));
        assertThrows(IllegalArgumentException.class,
                () -> new VehicleState("V1", "ZONE_A", 50.0, 3, null));
    }

    // ---------------------------------------------------------------- assignRequest

    @Test
    @DisplayName("assignRequest adds requests in order up to capacity (boundary: count == capacity)")
    void assignUpToCapacity() {
        vehicle.assignRequest("R1");
        vehicle.assignRequest("R2");

        assertEquals(List.of("R1", "R2"), vehicle.getAssignedRequestIds());
        assertEquals(0, vehicle.getRemainingCapacity());
        assertTrue(vehicle.isAssigned("R1"));
        assertTrue(vehicle.isAssigned("R2"));
    }

    @Test
    @DisplayName("assignRequest beyond capacity throws IllegalStateException and changes nothing")
    void assignBeyondCapacityFails() {
        vehicle.assignRequest("R1");
        vehicle.assignRequest("R2");

        assertThrows(IllegalStateException.class, () -> vehicle.assignRequest("R3"));

        assertEquals(List.of("R1", "R2"), vehicle.getAssignedRequestIds());
        assertFalse(vehicle.isAssigned("R3"));
    }

    @Test
    @DisplayName("assignRequest rejects a duplicate request ID and changes nothing")
    void assignDuplicateFails() {
        vehicle.assignRequest("R1");

        assertThrows(IllegalStateException.class, () -> vehicle.assignRequest("R1"));

        assertEquals(List.of("R1"), vehicle.getAssignedRequestIds());
    }

    @ParameterizedTest(name = "assignRequest rejects [{0}]")
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void assignRejectsBlankRequestId(String id) {
        assertThrows(IllegalArgumentException.class, () -> vehicle.assignRequest(id));
        assertEquals(0, vehicle.getAssignedCount());
    }

    // ---------------------------------------------------------------- completeRequest

    @Test
    @DisplayName("completeRequest removes the request and frees capacity")
    void completeFreesCapacity() {
        vehicle.assignRequest("R1");
        vehicle.assignRequest("R2");

        vehicle.completeRequest("R1");

        assertEquals(List.of("R2"), vehicle.getAssignedRequestIds());
        assertEquals(1, vehicle.getRemainingCapacity());
        vehicle.assignRequest("R3"); // capacity is available again
        assertEquals(List.of("R2", "R3"), vehicle.getAssignedRequestIds());
    }

    @Test
    @DisplayName("completeRequest on a request that is not assigned throws IllegalStateException")
    void completeUnknownRequestFails() {
        vehicle.assignRequest("R1");

        assertThrows(IllegalStateException.class, () -> vehicle.completeRequest("R9"));

        assertEquals(List.of("R1"), vehicle.getAssignedRequestIds());
    }

    @ParameterizedTest(name = "completeRequest rejects [{0}]")
    @NullAndEmptySource
    @ValueSource(strings = {" "})
    void completeRejectsBlankRequestId(String id) {
        assertThrows(IllegalArgumentException.class, () -> vehicle.completeRequest(id));
    }

    // ---------------------------------------------------------------- moveTo

    @Test
    @DisplayName("moveTo changes the zone; moving to the same zone is allowed")
    void moveToChangesZone() {
        vehicle.moveTo("ZONE_B");
        assertEquals("ZONE_B", vehicle.getCurrentZone());

        vehicle.moveTo("ZONE_B");
        assertEquals("ZONE_B", vehicle.getCurrentZone());
    }

    @ParameterizedTest(name = "moveTo rejects [{0}]")
    @NullAndEmptySource
    @ValueSource(strings = {" "})
    void moveToRejectsBlankZone(String zone) {
        assertThrows(IllegalArgumentException.class, () -> vehicle.moveTo(zone));
        assertEquals("ZONE_A", vehicle.getCurrentZone());
    }

    // ---------------------------------------------------------------- battery

    @Test
    @DisplayName("drainBattery reduces the level; draining exactly to 0.0 is allowed (boundary)")
    void drainBattery() {
        vehicle.drainBattery(30.5);
        assertEquals(49.5, vehicle.getBatteryPercent(), DELTA);

        vehicle.drainBattery(49.5);
        assertEquals(0.0, vehicle.getBatteryPercent(), DELTA);
    }

    @Test
    @DisplayName("drainBattery by 0 changes nothing")
    void drainZeroIsNoOp() {
        vehicle.drainBattery(0.0);
        assertEquals(80.0, vehicle.getBatteryPercent(), DELTA);
    }

    @Test
    @DisplayName("drainBattery below 0 throws IllegalStateException and changes nothing")
    void drainTooMuchFails() {
        assertThrows(IllegalStateException.class, () -> vehicle.drainBattery(80.0001));
        assertEquals(80.0, vehicle.getBatteryPercent(), DELTA);
    }

    @ParameterizedTest(name = "drainBattery rejects amount {0}")
    @ValueSource(doubles = {-0.0001, -5.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void drainRejectsInvalidAmount(double amount) {
        assertThrows(IllegalArgumentException.class, () -> vehicle.drainBattery(amount));
        assertEquals(80.0, vehicle.getBatteryPercent(), DELTA);
    }

    @Test
    @DisplayName("rechargeBattery adds charge and is capped at 100.0 (boundary)")
    void rechargeBattery() {
        vehicle.rechargeBattery(10.0);
        assertEquals(90.0, vehicle.getBatteryPercent(), DELTA);

        vehicle.rechargeBattery(10.0);
        assertEquals(100.0, vehicle.getBatteryPercent(), DELTA);

        vehicle.rechargeBattery(50.0);
        assertEquals(100.0, vehicle.getBatteryPercent(), DELTA);
    }

    @ParameterizedTest(name = "rechargeBattery rejects amount {0}")
    @ValueSource(doubles = {-0.0001, -5.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void rechargeRejectsInvalidAmount(double amount) {
        assertThrows(IllegalArgumentException.class, () -> vehicle.rechargeBattery(amount));
        assertEquals(80.0, vehicle.getBatteryPercent(), DELTA);
    }

    // ---------------------------------------------------------------- copy

    @Test
    @DisplayName("copy() has equal values but shares no state with the original")
    void copyIsIndependent() {
        vehicle.assignRequest("R1");

        VehicleState copy = vehicle.copy();
        assertNotSame(vehicle, copy);
        assertEquals(vehicle.getVehicleId(), copy.getVehicleId());
        assertEquals(vehicle.getAssignedRequestIds(), copy.getAssignedRequestIds());

        copy.assignRequest("R2");
        copy.moveTo("ZONE_B");
        copy.drainBattery(10.0);

        assertEquals(List.of("R1"), vehicle.getAssignedRequestIds());
        assertEquals("ZONE_A", vehicle.getCurrentZone());
        assertEquals(80.0, vehicle.getBatteryPercent(), DELTA);
    }

    // ---------------------------------------------------------------- rep exposure audit

    @Test
    @DisplayName("Rep exposure: changing the input collection after construction does not affect the vehicle")
    void constructorMakesDefensiveCopyOfInput() {
        List<String> input = new ArrayList<>(List.of("R1"));
        VehicleState v = new VehicleState("V1", "ZONE_A", 50.0, 3, input);

        input.add("R2");
        input.clear();

        assertEquals(List.of("R1"), v.getAssignedRequestIds());
        assertEquals(1, v.getAssignedCount());
    }

    @Test
    @DisplayName("Rep exposure: the list returned by the getter cannot be modified")
    void getterReturnsUnmodifiableList() {
        vehicle.assignRequest("R1");
        List<String> ids = vehicle.getAssignedRequestIds();

        assertThrows(UnsupportedOperationException.class, () -> ids.add("R_HACK"));
        assertThrows(UnsupportedOperationException.class, () -> ids.remove("R1"));
        assertThrows(UnsupportedOperationException.class, () -> ids.clear());
        assertThrows(UnsupportedOperationException.class, () -> ids.set(0, "R_HACK"));

        assertEquals(List.of("R1"), vehicle.getAssignedRequestIds());
    }

    @Test
    @DisplayName("Rep exposure: a returned list is a snapshot that never changes afterwards")
    void getterReturnsSnapshot() {
        vehicle.assignRequest("R1");
        List<String> before = vehicle.getAssignedRequestIds();

        vehicle.assignRequest("R2");
        vehicle.completeRequest("R1");

        assertEquals(List.of("R1"), before);
        assertEquals(List.of("R2"), vehicle.getAssignedRequestIds());
    }

    @Test
    @DisplayName("Rep exposure: every declared instance field is private")
    void allFieldsArePrivate() {
        for (Field field : VehicleState.class.getDeclaredFields()) {
            if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            assertTrue(Modifier.isPrivate(field.getModifiers()), "Field is not private: " + field.getName());
        }
    }

    // ---------------------------------------------------------------- checkRep (whitebox)

    @Test
    @DisplayName("checkRep detects a corrupted battery level (needs -ea)")
    void checkRepDetectsCorruptBattery() throws Exception {
        assumeTrue(assertionsEnabled(), "assertions are disabled; run with -ea");
        Field battery = VehicleState.class.getDeclaredField("batteryPercent");
        battery.setAccessible(true);
        battery.setDouble(vehicle, 150.0);

        assertThrows(AssertionError.class, () -> vehicle.getVehicleId());
    }

    @Test
    @DisplayName("checkRep detects duplicate IDs and capacity overflow in the list (needs -ea)")
    @SuppressWarnings("unchecked")
    void checkRepDetectsCorruptAssignments() throws Exception {
        assumeTrue(assertionsEnabled(), "assertions are disabled; run with -ea");
        Field ids = VehicleState.class.getDeclaredField("assignedRequestIds");
        ids.setAccessible(true);
        List<String> internal = (List<String>) ids.get(vehicle);

        internal.add("R1");
        internal.add("R1"); // duplicate
        assertThrows(AssertionError.class, () -> vehicle.getBatteryPercent());

        internal.clear();
        internal.addAll(List.of("R1", "R2", "R3")); // exceeds capacity 2
        assertThrows(AssertionError.class, () -> vehicle.getBatteryPercent());
    }

    @Test
    @DisplayName("toString mentions id and zone")
    void toStringIsInformative() {
        String text = vehicle.toString();
        assertTrue(text.contains("V1"));
        assertTrue(text.contains("ZONE_A"));
    }

    private static boolean assertionsEnabled() {
        boolean enabled = false;
        assert enabled = true; // intentional side effect
        return enabled;
    }
}
