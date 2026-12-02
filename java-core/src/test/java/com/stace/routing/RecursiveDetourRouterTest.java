package com.stace.routing;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Equivalence Partitioning and Boundary Value Analysis for {@link RecursiveDetourRouter}.
 *
 * <ul>
 *   <li>Partition 1 - Trivial / boundary: start equals end.</li>
 *   <li>Partition 2 - Direct unblocked path.</li>
 *   <li>Partition 3 - Blocked direct road, shortest unblocked detour is chosen.</li>
 *   <li>Partition 4 - Cycles / loops: termination without infinite recursion.</li>
 *   <li>Partition 5 - Disconnected target and invalid input (null graph, null/blank/unknown IDs).</li>
 *   <li>Immutability - the returned route cannot be modified and is a defensive copy.</li>
 * </ul>
 */
class RecursiveDetourRouterTest {

    private CityRoadGraph graph;
    private RecursiveDetourRouter router;

    @BeforeEach
    void setUp() {
        graph = new CityRoadGraph();
        router = new RecursiveDetourRouter();
    }

    // ---------------------------------------------------------------------------------------
    // Partition 1: Trivial / boundary - start equals end
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("P1: start equals end returns single-element list")
    void sameStartAndDestinationReturnsSingleStation() {
        graph.addStation("ST_A");

        List<String> route = router.findDetourRoute(graph, "ST_A", "ST_A");

        assertEquals(List.of("ST_A"), route);
    }

    @Test
    @DisplayName("P1: start equals end ignores outgoing roads, even blocked or looping ones")
    void sameStartAndDestinationIgnoresRoads() {
        graph.addRoad("ST_A", "ST_B", 1.0, true);
        graph.addRoad("ST_B", "ST_A", 1.0, false);

        assertEquals(List.of("ST_A"), router.findDetourRoute(graph, "ST_A", "ST_A"));
    }

    // ---------------------------------------------------------------------------------------
    // Partition 2: Direct unblocked path
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("P2: direct open road returns [start, end]")
    void directUnblockedRoute() {
        graph.addRoad("ST_A", "ST_B", 3.5, false);

        assertEquals(List.of("ST_A", "ST_B"), router.findDetourRoute(graph, "ST_A", "ST_B"));
    }

    @Test
    @DisplayName("P2 boundary: smallest positive distance is accepted and routed")
    void directRouteWithVerySmallDistance() {
        graph.addRoad("ST_A", "ST_B", Double.MIN_VALUE, false);

        assertEquals(List.of("ST_A", "ST_B"), router.findDetourRoute(graph, "ST_A", "ST_B"));
    }

    // ---------------------------------------------------------------------------------------
    // Partition 3: Blocked road, detour
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("P3: blocked direct road -> shortest unblocked detour among several")
    void blockedDirectRoadSelectsShortestDetour() {
        graph.addRoad("ST_A", "ST_D", 2.0, true);   // blocked direct road
        graph.addRoad("ST_A", "ST_B", 3.0, false);  // detour 1: 6.0 km
        graph.addRoad("ST_B", "ST_D", 3.0, false);
        graph.addRoad("ST_A", "ST_C", 5.0, false);  // detour 2: 10.0 km
        graph.addRoad("ST_C", "ST_D", 5.0, false);

        assertEquals(List.of("ST_A", "ST_B", "ST_D"), router.findDetourRoute(graph, "ST_A", "ST_D"));
    }

    @Test
    @DisplayName("P3: shortest means fewest kilometres, not fewest hops")
    void shortestByDistanceNotByHops() {
        graph.addRoad("ST_A", "ST_D", 10.0, false); // 1 hop, 10 km
        graph.addRoad("ST_A", "ST_B", 1.0, false);  // 3 hops, 3 km
        graph.addRoad("ST_B", "ST_C", 1.0, false);
        graph.addRoad("ST_C", "ST_D", 1.0, false);

        assertEquals(List.of("ST_A", "ST_B", "ST_C", "ST_D"),
                router.findDetourRoute(graph, "ST_A", "ST_D"));
    }

    @Test
    @DisplayName("P3: blocked road is never used, even if it is the only connection")
    void onlyBlockedConnectionMeansNoRoute() {
        graph.addRoad("ST_A", "ST_B", 1.0, true);

        assertTrue(router.findDetourRoute(graph, "ST_A", "ST_B").isEmpty());
    }

    @Test
    @DisplayName("P3: a blocked road in the middle of a chain breaks that chain")
    void blockedMiddleSegmentBreaksChain() {
        graph.addRoad("ST_A", "ST_B", 1.0, false);
        graph.addRoad("ST_B", "ST_C", 1.0, true);
        graph.addRoad("ST_C", "ST_D", 1.0, false);

        assertTrue(router.findDetourRoute(graph, "ST_A", "ST_D").isEmpty());
    }

    @Test
    @DisplayName("P3: backtracking releases stations so later branches can still use them")
    void backtrackingAllowsStationReuseAcrossBranches() {
        // Branch via B explores C first (dead end towards D is only via C->D being longer);
        // the optimal route A->C->D must still be found after backtracking from B->C.
        graph.addRoad("ST_A", "ST_B", 1.0, false);
        graph.addRoad("ST_B", "ST_C", 1.0, false);
        graph.addRoad("ST_C", "ST_D", 10.0, false); // A,B,C,D = 12
        graph.addRoad("ST_A", "ST_C", 3.0, false);  // A,C,D = 13  (worse)
        graph.addRoad("ST_A", "ST_E", 1.0, false);
        graph.addRoad("ST_E", "ST_D", 2.0, false);  // A,E,D = 3   (best)

        assertEquals(List.of("ST_A", "ST_E", "ST_D"), router.findDetourRoute(graph, "ST_A", "ST_D"));
    }

    @Test
    @DisplayName("P3: roads are directed - the reverse direction is not usable")
    void roadsAreDirected() {
        graph.addRoad("ST_A", "ST_B", 1.0, false);

        assertEquals(List.of("ST_A", "ST_B"), router.findDetourRoute(graph, "ST_A", "ST_B"));
        assertTrue(router.findDetourRoute(graph, "ST_B", "ST_A").isEmpty());
    }

    @Test
    @DisplayName("P3: parallel roads - the shorter open one wins, blocked one is ignored")
    void parallelRoadsChooseShortestOpen() {
        graph.addRoad("ST_A", "ST_B", 1.0, true);
        graph.addRoad("ST_A", "ST_B", 9.0, false);
        graph.addRoad("ST_A", "ST_B", 4.0, false);
        graph.addRoad("ST_B", "ST_C", 1.0, false);

        assertEquals(List.of("ST_A", "ST_B", "ST_C"), router.findDetourRoute(graph, "ST_A", "ST_C"));
    }

    @Test
    @DisplayName("P3 boundary: two equally short routes -> the first inserted one is returned")
    void tieBreaksByInsertionOrder() {
        graph.addRoad("ST_A", "ST_B", 2.0, false);
        graph.addRoad("ST_B", "ST_D", 2.0, false);
        graph.addRoad("ST_A", "ST_C", 2.0, false);
        graph.addRoad("ST_C", "ST_D", 2.0, false);

        assertEquals(List.of("ST_A", "ST_B", "ST_D"), router.findDetourRoute(graph, "ST_A", "ST_D"));
    }

    // ---------------------------------------------------------------------------------------
    // Partition 4: Cycles / loops
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("P4: cycle A->B->C->A with unreachable target terminates and returns []")
    void cyclicGraphWithNoPathTerminatesCleanly() {
        graph.addRoad("ST_A", "ST_B", 1.0, false);
        graph.addRoad("ST_B", "ST_C", 1.0, false);
        graph.addRoad("ST_C", "ST_A", 1.0, false); // cycle
        graph.addStation("ST_Z");                  // disconnected target

        List<String> route = assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> router.findDetourRoute(graph, "ST_A", "ST_Z"));

        assertTrue(route.isEmpty());
    }

    @Test
    @DisplayName("P4: cycle that also has an exit still finds the exit route")
    void cycleWithExitFindsRoute() {
        graph.addRoad("ST_A", "ST_B", 1.0, false);
        graph.addRoad("ST_B", "ST_C", 1.0, false);
        graph.addRoad("ST_C", "ST_A", 1.0, false);
        graph.addRoad("ST_C", "ST_D", 1.0, false);

        assertEquals(List.of("ST_A", "ST_B", "ST_C", "ST_D"),
                router.findDetourRoute(graph, "ST_A", "ST_D"));
    }

    @Test
    @DisplayName("P4: self-loop road does not cause infinite recursion")
    void selfLoopIsHandled() {
        graph.addRoad("ST_A", "ST_A", 1.0, false);
        graph.addRoad("ST_A", "ST_B", 2.0, false);

        assertEquals(List.of("ST_A", "ST_B"), router.findDetourRoute(graph, "ST_A", "ST_B"));
    }

    @Test
    @DisplayName("P4: dense fully-connected cluster with isolated target terminates in time")
    void denseCyclicClusterTerminates() {
        int n = 8;
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (i != j) {
                    graph.addRoad("ST_" + i, "ST_" + j, 1.0 + i + j, false);
                }
            }
        }
        graph.addStation("ST_ISOLATED");

        List<String> route = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> router.findDetourRoute(graph, "ST_0", "ST_ISOLATED"));

        assertTrue(route.isEmpty());
    }

    @Test
    @DisplayName("P4: long chain (depth 1000) completes without StackOverflowError")
    void longChainDoesNotOverflowStack() {
        int n = 1000;
        for (int i = 0; i < n; i++) {
            graph.addRoad("ST_" + i, "ST_" + (i + 1), 1.0, false);
        }

        List<String> route = assertDoesNotThrow(() -> router.findDetourRoute(graph, "ST_0", "ST_" + n));

        assertEquals(n + 1, route.size());
        assertEquals("ST_0", route.get(0));
        assertEquals("ST_" + n, route.get(n));
    }

    // ---------------------------------------------------------------------------------------
    // Partition 5: Disconnected target / invalid input
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("P5: existing but unreachable target returns empty list")
    void disconnectedTargetReturnsEmptyList() {
        graph.addRoad("ST_A", "ST_B", 1.0, false);
        graph.addStation("ST_Z");

        assertTrue(router.findDetourRoute(graph, "ST_A", "ST_Z").isEmpty());
    }

    @Test
    @DisplayName("P5: unknown station IDs throw IllegalArgumentException")
    void unknownStationThrows() {
        graph.addStation("ST_A");

        assertThrows(IllegalArgumentException.class, () -> router.findDetourRoute(graph, "ST_A", "UNKNOWN"));
        assertThrows(IllegalArgumentException.class, () -> router.findDetourRoute(graph, "UNKNOWN", "ST_A"));
        assertThrows(IllegalArgumentException.class, () -> router.findDetourRoute(graph, "NOPE_1", "NOPE_2"));
    }

    @Test
    @DisplayName("P5: unknown station is rejected even when start equals end")
    void unknownStationRejectedBeforeTrivialShortcut() {
        assertThrows(IllegalArgumentException.class, () -> router.findDetourRoute(graph, "GHOST", "GHOST"));
    }

    @Test
    @DisplayName("P5: null graph throws IllegalArgumentException")
    void nullGraphThrows() {
        assertThrows(IllegalArgumentException.class, () -> router.findDetourRoute(null, "ST_A", "ST_A"));
    }

    @Test
    @DisplayName("P5: null start or end station throws IllegalArgumentException")
    void nullStationIdsThrow() {
        graph.addStation("ST_A");

        assertThrows(IllegalArgumentException.class, () -> router.findDetourRoute(graph, null, "ST_A"));
        assertThrows(IllegalArgumentException.class, () -> router.findDetourRoute(graph, "ST_A", null));
        assertThrows(IllegalArgumentException.class, () -> router.findDetourRoute(graph, null, null));
    }

    @ParameterizedTest(name = "P5: invalid station ID [{0}] is rejected")
    @NullAndEmptySource
    @ValueSource(strings = {" ", "   ", "\t", "st_a"}) // blank values and wrong-case (unknown) ID
    void invalidStationIdsAreRejected(String badId) {
        graph.addStation("ST_A");

        assertThrows(IllegalArgumentException.class, () -> router.findDetourRoute(graph, badId, "ST_A"));
        assertThrows(IllegalArgumentException.class, () -> router.findDetourRoute(graph, "ST_A", badId));
    }

    // ---------------------------------------------------------------------------------------
    // Immutability / defensive copy
    // ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("Immutability: returned route rejects add, set and remove")
    void returnedRouteIsUnmodifiable() {
        graph.addRoad("ST_A", "ST_B", 2.0, false);

        List<String> route = router.findDetourRoute(graph, "ST_A", "ST_B");

        assertThrows(UnsupportedOperationException.class, () -> route.add("ST_HACK"));
        assertThrows(UnsupportedOperationException.class, () -> route.set(0, "ST_HACK"));
        assertThrows(UnsupportedOperationException.class, () -> route.remove(0));
        assertEquals(List.of("ST_A", "ST_B"), route);
    }

    @Test
    @DisplayName("Immutability: trivial and empty results are unmodifiable too")
    void trivialAndEmptyResultsAreUnmodifiable() {
        graph.addStation("ST_A");
        graph.addStation("ST_Z");

        List<String> trivial = router.findDetourRoute(graph, "ST_A", "ST_A");
        List<String> empty = router.findDetourRoute(graph, "ST_A", "ST_Z");

        assertThrows(UnsupportedOperationException.class, () -> trivial.add("ST_HACK"));
        assertThrows(UnsupportedOperationException.class, () -> empty.add("ST_HACK"));
    }

    @Test
    @DisplayName("Defensive copy: later changes to the graph do not alter a returned route")
    void returnedRouteIsSnapshotOfTheGraph() {
        graph.addRoad("ST_A", "ST_B", 5.0, false);
        List<String> before = router.findDetourRoute(graph, "ST_A", "ST_B");

        graph.addRoad("ST_A", "ST_C", 1.0, false);
        graph.addRoad("ST_C", "ST_B", 1.0, false);

        assertEquals(List.of("ST_A", "ST_B"), before);
        assertEquals(List.of("ST_A", "ST_C", "ST_B"), router.findDetourRoute(graph, "ST_A", "ST_B"));
    }

    @Test
    @DisplayName("Repeatable: the same query on the same router gives the same answer")
    void repeatedQueriesAreConsistent() {
        graph.addRoad("ST_A", "ST_B", 1.0, false);
        graph.addRoad("ST_B", "ST_C", 1.0, false);

        List<String> first = router.findDetourRoute(graph, "ST_A", "ST_C");
        List<String> second = router.findDetourRoute(graph, "ST_A", "ST_C");

        assertEquals(first, second);
    }
}
