package com.stace.model;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Equivalence Partitions:
 * - Valid: lat[-90, 90], lon[-180, 180], battery[0, 100], valid lists.
 * - Invalid: lat < -90 or > 90, lon < -180 or > 180, battery < 0 or > 100, null vehicleId, null list.
 * Boundary Values: -90, 90, -180, 180, 0, 100.
 */
class FleetTelemetryTest {
    @Test
    void testValid() {
        List<String> orders = new ArrayList<>();
        orders.add("O1");
        FleetTelemetry ft = new FleetTelemetry("V1", 0, 0, 50, orders);
        assertEquals("V1", ft.getVehicleId());
    }

    @Test
    void testImmutability() {
        List<String> orders = new ArrayList<>();
        orders.add("O1");
        FleetTelemetry ft = new FleetTelemetry("V1", 0, 0, 50, orders);
        orders.add("O2");
        assertNotEquals(2, ft.getActiveOrderIds().size());
        assertThrows(UnsupportedOperationException.class, () -> ft.getActiveOrderIds().add("O3"));
    }

    @Test
    void testInvalid() {
        assertThrows(IllegalArgumentException.class, () -> new FleetTelemetry("V1", 91, 0, 50, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new FleetTelemetry("V1", 0, 181, 50, List.of()));
    }
}
