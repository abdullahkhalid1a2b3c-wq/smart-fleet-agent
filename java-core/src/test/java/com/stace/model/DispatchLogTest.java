package com.stace.model;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Equivalence Partitions:
 * - Valid: non-blank strings, valid maps.
 * - Invalid: blank fields, null map keys/values.
 */
class DispatchLogTest {
    @Test
    void testValid() {
        assertDoesNotThrow(() -> new DispatchLog("L1", "V1", "DISPATCH", Instant.now(), Map.of("key", "val")));
    }

    @Test
    void testImmutability() {
        Map<String, String> map = new HashMap<>();
        map.put("key", "val");
        DispatchLog log = new DispatchLog("L1", "V1", "DISPATCH", Instant.now(), map);
        map.put("key2", "val2");
        assertEquals(1, log.getMetadata().size());
        assertThrows(UnsupportedOperationException.class, () -> log.getMetadata().put("key3", "val3"));
    }
}
