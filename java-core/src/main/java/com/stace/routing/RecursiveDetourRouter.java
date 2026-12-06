package com.stace.routing;

import com.stace.routing.CityRoadGraph.RoadEdge;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Recursive depth-first, backtracking route planner that finds the shortest <em>unblocked</em>
 * detour between two stations of a {@link CityRoadGraph}.
 *
 * <p>The search enumerates simple paths (no station is visited twice on one path) and uses
 * branch-and-bound pruning: a partial path that is already as long as the best complete route found
 * so far is abandoned. Blocked roads are never used.
 *
 * <p><b>Cost note:</b> the number of simple paths can grow exponentially with the number of
 * stations in dense graphs. Pruning reduces the work in practice, but this router is intended for
 * the small and medium station networks of a dispatch zone.
 *
 * <p>The router is stateless; one instance may be shared and used from several threads as long as
 * the {@link CityRoadGraph} passed in is not modified while a search is running.
 */
public final class RecursiveDetourRouter {

    /** Mutable holder for the best complete route found so far during one search. */
    private static final class BestRoute {
        private double minDistance = Double.POSITIVE_INFINITY;
        private List<String> path = Collections.emptyList();
    }

    /**
     * Finds the shortest unblocked path from {@code startStation} to {@code endStation}.
     *
     * <p><b>Preconditions:</b>
     * <ul>
     *   <li>{@code graph} is non-null.</li>
     *   <li>{@code startStation} and {@code endStation} are non-null and exist in {@code graph}.</li>
     * </ul>
     *
     * <p><b>Postconditions:</b>
     * <ul>
     *   <li>If {@code startStation.equals(endStation)}, returns the single-element list
     *       {@code [startStation]}.</li>
     *   <li>Otherwise, if a sequence of unblocked roads connects the two stations, returns an
     *       unmodifiable list of station IDs, beginning with {@code startStation} and ending with
     *       {@code endStation}, that forms a minimum-total-distance simple path. If several paths
     *       have exactly the same minimum distance, the one found first (in road insertion order)
     *       is returned.</li>
     *   <li>If no unblocked path exists, returns an empty unmodifiable list.</li>
     *   <li>The returned list is a defensive copy: it never shares state with the search, and later
     *       changes to {@code graph} do not affect it.</li>
     *   <li>{@code graph} is not modified.</li>
     * </ul>
     *
     * @param graph        the city road network
     * @param startStation the origin station ID
     * @param endStation   the destination station ID
     * @return an unmodifiable ordered list of station IDs from start to end, or an empty
     *         unmodifiable list if the destination is unreachable over unblocked roads
     * @throws IllegalArgumentException if {@code graph} is null, or if either station ID is null,
     *                                  blank or not present in {@code graph}
     */
    public List<String> findDetourRoute(CityRoadGraph graph, String startStation, String endStation) {
        if (graph == null) {
            throw new IllegalArgumentException("Graph must not be null.");
        }
        if (!graph.hasStation(startStation) || !graph.hasStation(endStation)) {
            throw new IllegalArgumentException(
                    "Start and end stations must exist in the graph: start=" + startStation
                            + ", end=" + endStation);
        }
        if (startStation.equals(endStation)) {
            return List.of(startStation);
        }

        Set<String> visited = new HashSet<>();
        List<String> currentPath = new ArrayList<>();
        BestRoute best = new BestRoute();

        visited.add(startStation);
        currentPath.add(startStation);

        searchRecursive(graph, startStation, endStation, 0.0, visited, currentPath, best);

        // List.copyOf returns an unmodifiable copy; an unreachable target yields an empty list.
        return List.copyOf(best.path);
    }

    /**
     * Recursive depth-first backtracking search over unblocked roads.
     *
     * <p><b>Preconditions:</b> {@code current} is the last element of {@code currentPath} and is
     * contained in {@code visited}; {@code currentDist} is the total length of {@code currentPath};
     * {@code best.minDistance} is the length of the best complete route found so far (infinity if
     * none).
     *
     * <p><b>Postconditions:</b> {@code visited} and {@code currentPath} are restored to exactly
     * their state at entry; {@code best} holds the shortest complete route found among all paths
     * that extend {@code currentPath}, or is unchanged if none is shorter than the previous best.
     *
     * <p><b>Base Case 1 - Target reached (success):</b> {@code current.equals(target)}. The path is
     * a valid candidate. If {@code currentDist < best.minDistance}, a copy of {@code currentPath}
     * and its distance are recorded in {@code best}. The method then returns without recursing.
     *
     * <p><b>Base Case 2 - Branch-and-bound pruning:</b> {@code currentDist >= best.minDistance}.
     * Because every road length is strictly positive, extending this path can only make it longer,
     * so it can never beat the recorded best route. The branch is abandoned and the method returns.
     * (Using {@code >=} also means that among routes of equal length the first one found is kept.)
     *
     * <p><b>Base Case 3 - Dead end / cycle avoidance:</b> every outgoing road of {@code current} is
     * blocked or leads to a station that is already in {@code visited}. The loop makes no
     * recursive call, so the stack frame unwinds and the search backtracks to the previous
     * station.
     *
     * <p><b>Termination Guarantee:</b> let V be the finite set of stations in the graph. Before each
     * recursive call, a previously unvisited station v (v not in {@code visited}) is added to
     * {@code visited}, so the measure |V \ visited| &gt;= 0 strictly decreases by 1 per level of
     * recursion depth. The measure can never go below 0, hence the recursion depth is bounded by
     * |V| and every call chain ends in one of the three base cases above, even when the graph
     * contains directed cycles. A station is removed from {@code visited} only when its frame
     * returns (backtracking), so each loop iteration at every level is finite and the whole search
     * terminates.
     *
     * @param graph       the road network being searched
     * @param current     the station the search has just arrived at
     * @param target      the destination station
     * @param currentDist total length in kilometres of {@code currentPath}
     * @param visited     stations on the current path (used for cycle avoidance)
     * @param currentPath the current path from the start station to {@code current}
     * @param best        holder of the best complete route found so far
     */
    private void searchRecursive(
            CityRoadGraph graph,
            String current,
            String target,
            double currentDist,
            Set<String> visited,
            List<String> currentPath,
            BestRoute best) {

        // Base Case 1: target reached.
        if (current.equals(target)) {
            if (currentDist < best.minDistance) {
                best.minDistance = currentDist;
                best.path = new ArrayList<>(currentPath);
            }
            return;
        }

        // Base Case 2: branch-and-bound pruning.
        if (currentDist >= best.minDistance) {
            return;
        }

        // Recursive step; Base Case 3 occurs implicitly when no edge qualifies.
        for (RoadEdge edge : graph.getOutgoingRoads(current)) {
            if (edge.isBlocked()) {
                continue;
            }
            String next = edge.getDestination();
            if (visited.contains(next)) {
                continue;
            }

            visited.add(next);
            currentPath.add(next);

            searchRecursive(graph, next, target, currentDist + edge.getDistanceKm(), visited, currentPath, best);

            // Backtrack: undo the choice so other branches can use this station.
            currentPath.remove(currentPath.size() - 1);
            visited.remove(next);
        }
    }
}
