package com.stace.adt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.stace.model.PickupRequest;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Whitebox tests for {@link FleetDispatchGrid}.
 *
 * <p>Equivalence partitions: registered vs. unregistered zones; known vs. unknown vs. duplicate
 * vehicle and request IDs; vehicle with spare capacity vs. full vehicle; request pending vs.
 * assigned vs. unknown.
 */
class FleetDispatchGridTest {

    private FleetDispatchGrid grid;

    @BeforeEach
    void setUp() {
        grid = new FleetDispatchGrid(List.of("ZONE_A", "ZONE_B"));
    }

    private static PickupRequest request(String id) {
        return new PickupRequest(id, 10.0, 20.0, 11.0, 21.0, 3, Instant.parse("2026-01-01T10:00:00Z"));
    }

    private static VehicleState vehicle(String id, String zone, int capacity) {
        return new VehicleState(id, zone, 90.0, capacity);
    }

    // ---------------------------------------------------------------- zones

    @Test
    @DisplayName("Constructor registers the initial zones; empty constructor gives an empty grid")
    void constructors() {
        assertEquals(Set.of("ZONE_A", "ZONE_B"), grid.getZones());
        assertTrue(new FleetDispatchGrid().getZones().isEmpty());
        assertEquals(0, new FleetDispatchGrid().getVehicleCount());
        assertEquals(0, new FleetDispatchGrid().getPendingCount());
    }

    @Test
    @DisplayName("Constructor rejects null collection and null or blank zone IDs")
    void constructorRejectsInvalidZones() {
        assertThrows(IllegalArgumentException.class, () -> new FleetDispatchGrid(null));
        assertThrows(IllegalArgumentException.class, () -> new FleetDispatchGrid(Arrays.asList("Z", null)));
        assertThrows(IllegalArgumentException.class, () -> new FleetDispatchGrid(List.of("Z", " ")));
    }

    @Test
    @DisplayName("registerZone adds a zone; registering it twice is a no-op returning false")
    void registerZone() {
        assertTrue(grid.registerZone("ZONE_C"));
        assertFalse(grid.registerZone("ZONE_C"));

        assertTrue(grid.hasZone("ZONE_C"));
        assertEquals(3, grid.getZones().size());
    }

    @ParameterizedTest(name = "registerZone rejects [{0}]")
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void registerZoneRejectsBlank(String zone) {
        assertThrows(IllegalArgumentException.class, () -> grid.registerZone(zone));
        assertEquals(2, grid.getZones().size());
    }

    @Test
    @DisplayName("hasZone / hasVehicle accept null and unknown IDs")
    void lookupsAcceptNull() {
        assertFalse(grid.hasZone(null));
        assertFalse(grid.hasZone("NOWHERE"));
        assertFalse(grid.hasVehicle(null));
        assertFalse(grid.hasVehicle("V_NONE"));
    }

    // ---------------------------------------------------------------- registerVehicle

    @Test
    @DisplayName("registerVehicle stores the vehicle")
    void registerVehicle() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));

        assertTrue(grid.hasVehicle("V1"));
        assertEquals(1, grid.getVehicleCount());
        assertEquals("ZONE_A", grid.getVehicle("V1").orElseThrow().getCurrentZone());
    }

    @Test
    @DisplayName("registerVehicle rejects null, duplicate ID and unregistered zone")
    void registerVehicleRejectsInvalid() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));

        assertThrows(IllegalArgumentException.class, () -> grid.registerVehicle(null));
        assertThrows(IllegalArgumentException.class, () -> grid.registerVehicle(vehicle("V1", "ZONE_B", 2)));
        assertThrows(IllegalArgumentException.class, () -> grid.registerVehicle(vehicle("V2", "NOWHERE", 2)));

        assertEquals(1, grid.getVehicleCount());
        assertFalse(grid.hasVehicle("V2"));
    }

    @Test
    @DisplayName("registerVehicle rejects a vehicle carrying a request that is pending or on another vehicle")
    void registerVehicleRejectsConflictingRequests() {
        grid.submitRequest(request("R1"));
        VehicleState carrier = new VehicleState("V9", "ZONE_A", 50.0, 2, List.of("R1"));
        assertThrows(IllegalArgumentException.class, () -> grid.registerVehicle(carrier)); // R1 is pending

        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        grid.dispatchRequest("R1", "V1");
        assertThrows(IllegalArgumentException.class, () -> grid.registerVehicle(carrier)); // R1 on V1
    }

    @Test
    @DisplayName("Duplicate assignment: two vehicles cannot both carry the same request")
    void sameRequestCannotBeOnTwoVehicles() {
        grid.registerVehicle(new VehicleState("V1", "ZONE_A", 50.0, 2, List.of("R1")));

        assertThrows(IllegalArgumentException.class,
                () -> grid.registerVehicle(new VehicleState("V2", "ZONE_A", 50.0, 2, List.of("R1"))));

        assertFalse(grid.hasVehicle("V2"));
    }

    // ---------------------------------------------------------------- updateVehicle / moveVehicle

    @Test
    @DisplayName("updateVehicle replaces the stored state")
    void updateVehicle() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        VehicleState changed = new VehicleState("V1", "ZONE_B", 40.0, 3);

        grid.updateVehicle(changed);

        VehicleState stored = grid.getVehicle("V1").orElseThrow();
        assertEquals("ZONE_B", stored.getCurrentZone());
        assertEquals(40.0, stored.getBatteryPercent(), 1e-9);
        assertEquals(3, stored.getMaxCapacity());
    }

    @Test
    @DisplayName("updateVehicle rejects null, unknown vehicle, unregistered zone and conflicting requests")
    void updateVehicleRejectsInvalid() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        grid.registerVehicle(new VehicleState("V2", "ZONE_A", 50.0, 2, List.of("R5")));
        grid.submitRequest(request("R1"));

        assertThrows(IllegalArgumentException.class, () -> grid.updateVehicle(null));
        assertThrows(IllegalArgumentException.class, () -> grid.updateVehicle(vehicle("V_NONE", "ZONE_A", 2)));
        assertThrows(IllegalArgumentException.class, () -> grid.updateVehicle(vehicle("V1", "NOWHERE", 2)));
        assertThrows(IllegalArgumentException.class,
                () -> grid.updateVehicle(new VehicleState("V1", "ZONE_A", 50.0, 2, List.of("R5")))); // on V2
        assertThrows(IllegalArgumentException.class,
                () -> grid.updateVehicle(new VehicleState("V1", "ZONE_A", 50.0, 2, List.of("R1")))); // pending

        assertEquals("ZONE_A", grid.getVehicle("V1").orElseThrow().getCurrentZone());
    }

    @Test
    @DisplayName("updateVehicle may keep the requests the same vehicle already carries")
    void updateVehicleKeepsOwnRequests() {
        grid.registerVehicle(new VehicleState("V1", "ZONE_A", 50.0, 2, List.of("R1")));

        grid.updateVehicle(new VehicleState("V1", "ZONE_B", 45.0, 2, List.of("R1")));

        assertEquals(List.of("R1"), grid.getVehicle("V1").orElseThrow().getAssignedRequestIds());
    }

    @Test
    @DisplayName("moveVehicle changes the zone; unknown vehicle or unregistered zone is rejected")
    void moveVehicle() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));

        grid.moveVehicle("V1", "ZONE_B");
        assertEquals("ZONE_B", grid.getVehicle("V1").orElseThrow().getCurrentZone());

        assertThrows(IllegalArgumentException.class, () -> grid.moveVehicle("V1", "NOWHERE"));
        assertThrows(IllegalArgumentException.class, () -> grid.moveVehicle("V_NONE", "ZONE_A"));
        assertThrows(IllegalArgumentException.class, () -> grid.moveVehicle(null, "ZONE_A"));
        assertThrows(IllegalArgumentException.class, () -> grid.moveVehicle("V1", null));
        assertEquals("ZONE_B", grid.getVehicle("V1").orElseThrow().getCurrentZone());
    }

    // ---------------------------------------------------------------- submitRequest

    @Test
    @DisplayName("submitRequest queues requests in submission order")
    void submitRequest() {
        grid.submitRequest(request("R1"));
        grid.submitRequest(request("R2"));

        List<String> ids = grid.getPendingRequests().stream().map(PickupRequest::getRequestId)
                .collect(Collectors.toList());
        assertEquals(List.of("R1", "R2"), ids);
        assertEquals(2, grid.getPendingCount());
    }

    @Test
    @DisplayName("submitRequest rejects null, a duplicate pending ID and an ID already on a vehicle")
    void submitRequestRejectsInvalid() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        grid.submitRequest(request("R1"));
        grid.submitRequest(request("R2"));
        grid.dispatchRequest("R2", "V1");

        assertThrows(IllegalArgumentException.class, () -> grid.submitRequest(null));
        assertThrows(IllegalArgumentException.class, () -> grid.submitRequest(request("R1"))); // pending
        assertThrows(IllegalArgumentException.class, () -> grid.submitRequest(request("R2"))); // assigned
        assertEquals(1, grid.getPendingCount());
    }

    // ---------------------------------------------------------------- dispatchRequest

    @Test
    @DisplayName("dispatchRequest moves the request from pending to the vehicle")
    void dispatchRequest() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        grid.submitRequest(request("R1"));

        grid.dispatchRequest("R1", "V1");

        assertEquals(0, grid.getPendingCount());
        assertEquals(List.of("R1"), grid.getVehicle("V1").orElseThrow().getAssignedRequestIds());
        assertEquals(Optional.of("V1"), grid.getVehicleHolding("R1"));
    }

    @Test
    @DisplayName("Capacity overflow: dispatch to a full vehicle fails atomically")
    void dispatchToFullVehicleFails() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 1)); // boundary: capacity 1
        grid.submitRequest(request("R1"));
        grid.submitRequest(request("R2"));
        grid.dispatchRequest("R1", "V1");

        assertThrows(IllegalStateException.class, () -> grid.dispatchRequest("R2", "V1"));

        assertEquals(1, grid.getPendingCount()); // R2 is still pending
        assertEquals(List.of("R1"), grid.getVehicle("V1").orElseThrow().getAssignedRequestIds());
        assertEquals(Optional.empty(), grid.getVehicleHolding("R2"));
    }

    @Test
    @DisplayName("Duplicate assignment: a dispatched request cannot be dispatched again")
    void dispatchTwiceFails() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        grid.registerVehicle(vehicle("V2", "ZONE_B", 2));
        grid.submitRequest(request("R1"));
        grid.dispatchRequest("R1", "V1");

        assertThrows(IllegalArgumentException.class, () -> grid.dispatchRequest("R1", "V2"));

        assertEquals(Optional.of("V1"), grid.getVehicleHolding("R1"));
        assertTrue(grid.getVehicle("V2").orElseThrow().getAssignedRequestIds().isEmpty());
    }

    @Test
    @DisplayName("dispatchRequest rejects unknown request, null IDs and unknown vehicle")
    void dispatchRejectsUnknown() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        grid.submitRequest(request("R1"));

        assertThrows(IllegalArgumentException.class, () -> grid.dispatchRequest("R_NONE", "V1"));
        assertThrows(IllegalArgumentException.class, () -> grid.dispatchRequest(null, "V1"));
        assertThrows(IllegalArgumentException.class, () -> grid.dispatchRequest("R1", "V_NONE"));
        assertThrows(IllegalArgumentException.class, () -> grid.dispatchRequest("R1", null));

        assertEquals(1, grid.getPendingCount()); // nothing changed
    }

    // ---------------------------------------------------------------- completeRequest

    @Test
    @DisplayName("completeRequest frees the vehicle's capacity")
    void completeRequest() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 1));
        grid.submitRequest(request("R1"));
        grid.submitRequest(request("R2"));
        grid.dispatchRequest("R1", "V1");

        grid.completeRequest("R1");

        assertEquals(Optional.empty(), grid.getVehicleHolding("R1"));
        grid.dispatchRequest("R2", "V1"); // capacity is free again
        assertEquals(List.of("R2"), grid.getVehicle("V1").orElseThrow().getAssignedRequestIds());
    }

    @Test
    @DisplayName("completeRequest rejects null, unknown and still-pending requests")
    void completeRequestRejectsInvalid() {
        grid.submitRequest(request("R1"));

        assertThrows(IllegalArgumentException.class, () -> grid.completeRequest(null));
        assertThrows(IllegalArgumentException.class, () -> grid.completeRequest("R_NONE"));
        assertThrows(IllegalArgumentException.class, () -> grid.completeRequest("R1")); // pending
        assertEquals(1, grid.getPendingCount());
    }

    // ---------------------------------------------------------------- queries

    @Test
    @DisplayName("getVehiclesInZone returns exactly the vehicles of that zone")
    void getVehiclesInZone() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        grid.registerVehicle(vehicle("V2", "ZONE_B", 2));
        grid.registerVehicle(vehicle("V3", "ZONE_A", 2));
        grid.registerZone("ZONE_EMPTY");

        List<String> inA = grid.getVehiclesInZone("ZONE_A").stream().map(VehicleState::getVehicleId)
                .collect(Collectors.toList());

        assertEquals(List.of("V1", "V3"), inA);
        assertEquals(1, grid.getVehiclesInZone("ZONE_B").size());
        assertTrue(grid.getVehiclesInZone("ZONE_EMPTY").isEmpty());
    }

    @Test
    @DisplayName("getVehiclesInZone follows vehicles when they move")
    void getVehiclesInZoneAfterMove() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        grid.moveVehicle("V1", "ZONE_B");

        assertTrue(grid.getVehiclesInZone("ZONE_A").isEmpty());
        assertEquals(1, grid.getVehiclesInZone("ZONE_B").size());
    }

    @ParameterizedTest(name = "getVehiclesInZone rejects [{0}]")
    @NullAndEmptySource
    @ValueSource(strings = {"NOWHERE", " "})
    void getVehiclesInZoneRejectsUnregistered(String zone) {
        assertThrows(IllegalArgumentException.class, () -> grid.getVehiclesInZone(zone));
    }

    @Test
    @DisplayName("getVehicle on an unknown or null ID returns an empty Optional")
    void getVehicleUnknown() {
        assertTrue(grid.getVehicle("V_NONE").isEmpty());
        assertTrue(grid.getVehicle(null).isEmpty());
        assertTrue(grid.getVehicleHolding(null).isEmpty());
    }

    // ---------------------------------------------------------------- rep exposure audit

    @Test
    @DisplayName("Rep exposure: initial zone collection is copied, later changes do not leak in")
    void constructorCopiesZones() {
        List<String> input = new ArrayList<>(List.of("ZONE_A"));
        FleetDispatchGrid g = new FleetDispatchGrid(input);

        input.add("ZONE_HACK");
        input.clear();

        assertEquals(Set.of("ZONE_A"), g.getZones());
    }

    @Test
    @DisplayName("Rep exposure: getZones is unmodifiable and a snapshot")
    void getZonesIsSafe() {
        Set<String> zones = grid.getZones();

        assertThrows(UnsupportedOperationException.class, () -> zones.add("ZONE_HACK"));
        assertThrows(UnsupportedOperationException.class, () -> zones.remove("ZONE_A"));
        assertThrows(UnsupportedOperationException.class, () -> zones.clear());

        grid.registerZone("ZONE_C");
        assertEquals(Set.of("ZONE_A", "ZONE_B"), zones);   // old snapshot unchanged
        assertTrue(grid.hasZone("ZONE_A"));
        assertEquals(3, grid.getZones().size());
    }

    @Test
    @DisplayName("Rep exposure: mutating a vehicle after registerVehicle does not change the grid")
    void registerVehicleStoresACopy() {
        VehicleState original = vehicle("V1", "ZONE_A", 2);
        grid.registerVehicle(original);

        original.assignRequest("R_HACK");
        original.moveTo("ZONE_B");
        original.drainBattery(50.0);

        VehicleState stored = grid.getVehicle("V1").orElseThrow();
        assertEquals("ZONE_A", stored.getCurrentZone());
        assertEquals(90.0, stored.getBatteryPercent(), 1e-9);
        assertTrue(stored.getAssignedRequestIds().isEmpty());
    }

    @Test
    @DisplayName("Rep exposure: mutating a vehicle after updateVehicle does not change the grid")
    void updateVehicleStoresACopy() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        VehicleState replacement = vehicle("V1", "ZONE_B", 2);
        grid.updateVehicle(replacement);

        replacement.moveTo("ZONE_A");

        assertEquals("ZONE_B", grid.getVehicle("V1").orElseThrow().getCurrentZone());
    }

    @Test
    @DisplayName("Rep exposure: mutating a vehicle returned by getVehicle does not change the grid")
    void getVehicleReturnsACopy() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));

        VehicleState leaked = grid.getVehicle("V1").orElseThrow();
        leaked.assignRequest("R_HACK");
        leaked.moveTo("ZONE_B");

        VehicleState stored = grid.getVehicle("V1").orElseThrow();
        assertNotSame(leaked, stored);
        assertEquals("ZONE_A", stored.getCurrentZone());
        assertTrue(stored.getAssignedRequestIds().isEmpty());
        assertEquals(Optional.empty(), grid.getVehicleHolding("R_HACK"));
    }

    @Test
    @DisplayName("Rep exposure: vehicle lists are unmodifiable and contain copies")
    void vehicleListsAreSafe() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));

        List<VehicleState> all = grid.getVehicles();
        List<VehicleState> inZone = grid.getVehiclesInZone("ZONE_A");

        assertThrows(UnsupportedOperationException.class, () -> all.add(vehicle("V_HACK", "ZONE_A", 1)));
        assertThrows(UnsupportedOperationException.class, () -> all.clear());
        assertThrows(UnsupportedOperationException.class, () -> inZone.remove(0));

        all.get(0).moveTo("ZONE_B");
        inZone.get(0).assignRequest("R_HACK");

        VehicleState stored = grid.getVehicle("V1").orElseThrow();
        assertEquals("ZONE_A", stored.getCurrentZone());
        assertTrue(stored.getAssignedRequestIds().isEmpty());
    }

    @Test
    @DisplayName("Rep exposure: pending list is unmodifiable and a snapshot")
    void pendingListIsSafe() {
        grid.submitRequest(request("R1"));
        List<PickupRequest> pending = grid.getPendingRequests();

        assertThrows(UnsupportedOperationException.class, () -> pending.add(request("R_HACK")));
        assertThrows(UnsupportedOperationException.class, () -> pending.clear());

        grid.submitRequest(request("R2"));
        assertEquals(1, pending.size());              // old snapshot unchanged
        assertEquals(2, grid.getPendingRequests().size());
    }

    @Test
    @DisplayName("Rep exposure: every declared instance field is private and final")
    void allFieldsArePrivateAndFinal() {
        for (Field field : FleetDispatchGrid.class.getDeclaredFields()) {
            if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            assertTrue(Modifier.isPrivate(field.getModifiers()), "Field is not private: " + field.getName());
            assertTrue(Modifier.isFinal(field.getModifiers()), "Field is not final: " + field.getName());
        }
    }

    // ---------------------------------------------------------------- checkRep (whitebox)

    @Test
    @DisplayName("checkRep detects a vehicle located in an unregistered zone (needs -ea)")
    void checkRepDetectsUnregisteredZone() throws Exception {
        assumeTrue(assertionsEnabled(), "assertions are disabled; run with -ea");
        internalVehicles().put("V_BAD", vehicle("V_BAD", "NOWHERE", 1));

        assertThrows(AssertionError.class, () -> grid.getZones());
    }

    @Test
    @DisplayName("checkRep detects a vehicle stored under the wrong key (needs -ea)")
    void checkRepDetectsKeyMismatch() throws Exception {
        assumeTrue(assertionsEnabled(), "assertions are disabled; run with -ea");
        internalVehicles().put("WRONG_KEY", vehicle("V1", "ZONE_A", 1));

        assertThrows(AssertionError.class, () -> grid.getZones());
    }

    @Test
    @DisplayName("checkRep detects one request assigned to two vehicles (needs -ea)")
    void checkRepDetectsDoubleAssignment() throws Exception {
        assumeTrue(assertionsEnabled(), "assertions are disabled; run with -ea");
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        grid.registerVehicle(vehicle("V2", "ZONE_A", 2));
        Map<String, VehicleState> internal = internalVehicles();

        internal.get("V1").assignRequest("R1");
        internal.get("V2").assignRequest("R1"); // corrupt the grid behind its back

        assertThrows(AssertionError.class, () -> grid.getVehicleCount());
    }

    @Test
    @DisplayName("checkRep detects a request that is both pending and assigned (needs -ea)")
    void checkRepDetectsPendingAndAssigned() throws Exception {
        assumeTrue(assertionsEnabled(), "assertions are disabled; run with -ea");
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        grid.submitRequest(request("R1"));

        internalVehicles().get("V1").assignRequest("R1"); // still pending as well

        assertThrows(AssertionError.class, () -> grid.getPendingCount());
    }

    @SuppressWarnings("unchecked")
    private Map<String, VehicleState> internalVehicles() throws Exception {
        Field field = FleetDispatchGrid.class.getDeclaredField("vehicles");
        field.setAccessible(true);
        return (Map<String, VehicleState>) field.get(grid);
    }

    private static boolean assertionsEnabled() {
        boolean enabled = false;
        assert enabled = true; // intentional side effect
        return enabled;
    }

    @Test
    @DisplayName("Full scenario: submit, dispatch, move, complete across zones")
    void endToEndScenario() {
        grid.registerVehicle(vehicle("V1", "ZONE_A", 2));
        grid.registerVehicle(vehicle("V2", "ZONE_B", 1));
        grid.submitRequest(request("R1"));
        grid.submitRequest(request("R2"));
        grid.submitRequest(request("R3"));

        grid.dispatchRequest("R1", "V1");
        grid.dispatchRequest("R2", "V1");
        grid.dispatchRequest("R3", "V2");
        grid.moveVehicle("V1", "ZONE_B");
        grid.completeRequest("R1");

        assertEquals(0, grid.getPendingCount());
        assertEquals(2, grid.getVehiclesInZone("ZONE_B").size());
        assertEquals(new HashSet<>(List.of("R2")),
                new HashSet<>(grid.getVehicle("V1").orElseThrow().getAssignedRequestIds()));
        assertEquals(Optional.of("V2"), grid.getVehicleHolding("R3"));
    }
}
