package com.stace.model;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Equivalence Partitions:
 * - Valid: priority[1, 5], coordinates in bounds.
 * - Invalid: priority < 1 or > 5, coords out of bounds, null strings.
 */
class PickupRequestTest {
    @Test
    void testValid() {
        assertDoesNotThrow(() -> new PickupRequest("R1", 0, 0, 0, 0, 1, Instant.now()));
    }

    @Test
    void testInvalidPriority() {
        assertThrows(IllegalArgumentException.class, () -> new PickupRequest("R1", 0, 0, 0, 0, 0, Instant.now()));
        assertThrows(IllegalArgumentException.class, () -> new PickupRequest("R1", 0, 0, 0, 0, 6, Instant.now()));
    }
}
