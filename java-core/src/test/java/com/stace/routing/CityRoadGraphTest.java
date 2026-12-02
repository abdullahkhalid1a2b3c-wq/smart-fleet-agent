package com.stace.routing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stace.routing.CityRoadGraph.RoadEdge;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Validation and immutability tests for {@link CityRoadGraph} and {@link RoadEdge}.
 *
 * <p>Valid distances: finite values greater than 0. Invalid distances: 0, negatives, NaN, infinity.
 * Boundary values: 0.0 (invalid) and {@link Double#MIN_VALUE} (valid).
 */
class CityRoadGraphTest {

    private CityRoadGraph graph;

    @BeforeEach
    void setUp() {
        graph = new CityRoadGraph();
    }

    @Test
    @DisplayName("addStation registers a station and is idempotent (keeps existing roads)")
    void addStationIsIdempotent() {
        graph.addRoad("ST_01", "ST_02", 1.0, false);
        graph.addStation("ST_01");

        assertTrue(graph.hasStation("ST_01"));
        assertEquals(1, graph.getOutgoingRoads("ST_01").size());
    }

    @ParameterizedTest(name = "addStation rejects [{0}]")
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void addStationRejectsNullAndBlank(String id) {
        assertThrows(IllegalArgumentException.class, () -> graph.addStation(id));
    }

    @Test
    @DisplayName("addRoad auto-registers both stations")
    void addRoadRegistersBothStations() {
        graph.addRoad("ST_01", "ST_02", 2.5, true);

        assertEquals(Set.of("ST_01", "ST_02"), graph.getStations());
        RoadEdge edge = graph.getOutgoingRoads("ST_01").get(0);
        assertEquals("ST_02", edge.getDestination());
        assertEquals(2.5, edge.getDistanceKm());
        assertTrue(edge.isBlocked());
        assertTrue(graph.getOutgoingRoads("ST_02").isEmpty());
    }

    @ParameterizedTest(name = "addRoad rejects invalid distance {0}")
    @ValueSource(doubles = {0.0, -0.0, -1.0, -0.0001, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void addRoadRejectsInvalidDistance(double distance) {
        assertThrows(IllegalArgumentException.class, () -> graph.addRoad("ST_01", "ST_02", distance, false));
    }

    @Test
    @DisplayName("addRoad boundary: smallest positive distance is accepted")
    void addRoadAcceptsSmallestPositiveDistance() {
        graph.addRoad("ST_01", "ST_02", Double.MIN_VALUE, false);

        assertEquals(1, graph.getOutgoingRoads("ST_01").size());
    }

    @ParameterizedTest(name = "addRoad rejects invalid station [{0}]")
    @NullAndEmptySource
    @ValueSource(strings = {" "})
    void addRoadRejectsInvalidStations(String id) {
        assertThrows(IllegalArgumentException.class, () -> graph.addRoad(id, "ST_02", 1.0, false));
        assertThrows(IllegalArgumentException.class, () -> graph.addRoad("ST_01", id, 1.0, false));
    }

    @Test
    @DisplayName("A rejected addRoad leaves the graph completely unchanged")
    void failedAddRoadIsAtomic() {
        assertThrows(IllegalArgumentException.class, () -> graph.addRoad("ST_01", "ST_02", -5.0, false));
        assertThrows(IllegalArgumentException.class, () -> graph.addRoad("ST_01", " ", 5.0, false));

        assertFalse(graph.hasStation("ST_01"));
        assertTrue(graph.getStations().isEmpty());
    }

    @Test
    @DisplayName("hasStation is false for null and unknown IDs")
    void hasStationHandlesNullAndUnknown() {
        assertFalse(graph.hasStation(null));
        assertFalse(graph.hasStation("ST_99"));
    }

    @Test
    @DisplayName("getOutgoingRoads throws for null or unknown station")
    void getOutgoingRoadsRejectsUnknownStation() {
        assertThrows(IllegalArgumentException.class, () -> graph.getOutgoingRoads(null));
        assertThrows(IllegalArgumentException.class, () -> graph.getOutgoingRoads("ST_99"));
    }

    @Test
    @DisplayName("getOutgoingRoads and getStations return unmodifiable views")
    void returnedCollectionsAreUnmodifiable() {
        graph.addRoad("ST_01", "ST_02", 1.0, false);

        List<RoadEdge> roads = graph.getOutgoingRoads("ST_01");
        Set<String> stations = graph.getStations();

        assertThrows(UnsupportedOperationException.class, () -> roads.add(new RoadEdge("ST_03", 1.0, false)));
        assertThrows(UnsupportedOperationException.class, () -> roads.clear());
        assertThrows(UnsupportedOperationException.class, () -> stations.add("ST_HACK"));
        assertThrows(UnsupportedOperationException.class, () -> stations.remove("ST_01"));
        assertEquals(1, graph.getOutgoingRoads("ST_01").size());
    }

    @Test
    @DisplayName("RoadEdge validates its constructor arguments and supports value equality")
    void roadEdgeValidationAndEquality() {
        assertThrows(IllegalArgumentException.class, () -> new RoadEdge(null, 1.0, false));
        assertThrows(IllegalArgumentException.class, () -> new RoadEdge("  ", 1.0, false));
        assertThrows(IllegalArgumentException.class, () -> new RoadEdge("ST_01", 0.0, false));

        RoadEdge a = new RoadEdge("ST_01", 1.5, false);
        RoadEdge b = new RoadEdge("ST_01", 1.5, false);
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertFalse(a.equals(new RoadEdge("ST_01", 1.5, true)));
    }
}
