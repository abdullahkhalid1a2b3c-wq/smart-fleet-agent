package com.stace.routing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A directed, weighted road network connecting city dispatch stations.
 *
 * <p>Stations are identified by non-blank {@link String} IDs such as {@code "ST_01"}. Roads are
 * directed: a road {@code A -> B} does not imply a road {@code B -> A}. Each road has a positive
 * length in kilometres and a flag telling whether it is currently blocked (accident, construction,
 * heavy traffic).
 *
 * <p><b>Abstraction Function:</b> {@code adjacencyList} maps each station ID to the list of roads
 * that leave that station, in insertion order. A station exists in the network if and only if it is
 * a key of the map.
 *
 * <p><b>Representation Invariant:</b>
 * <ul>
 *   <li>{@code adjacencyList} is non-null; no key is null or blank; no value is null.</li>
 *   <li>Every {@link RoadEdge} is non-null and every {@link RoadEdge#getDestination()} is itself a
 *       key of {@code adjacencyList} (no dangling roads).</li>
 * </ul>
 *
 * <p><b>Representation exposure:</b> every collection returned by this class is an unmodifiable
 * view, and {@link RoadEdge} is immutable, so callers cannot corrupt the internal state.
 *
 * <p>This class is not thread-safe; callers must synchronise externally if a graph is mutated while
 * being read by several threads.
 */
public final class CityRoadGraph {

    /**
     * Immutable road segment that leaves some station and arrives at {@link #getDestination()}.
     *
     * <p><b>Representation Invariant:</b> {@code destination} is non-null and non-blank;
     * {@code distanceKm} is finite and strictly positive.
     */
    public static final class RoadEdge {
        private final String destination;
        private final double distanceKm;
        private final boolean blocked;

        /**
         * Constructs an immutable road segment.
         *
         * <p><b>Preconditions:</b> {@code destination} is non-null and non-blank; {@code distanceKm}
         * is a finite number strictly greater than zero.
         *
         * <p><b>Postconditions:</b> a new {@code RoadEdge} holding exactly the given values is
         * returned, and it can never change afterwards.
         *
         * @param destination target station ID; must be non-null and non-blank
         * @param distanceKm  road length in kilometres; must be finite and strictly positive
         * @param blocked     {@code true} if the road segment is currently blocked
         * @throws IllegalArgumentException if {@code destination} is null or blank, or if
         *                                  {@code distanceKm} is NaN, infinite or not positive
         */
        public RoadEdge(String destination, double distanceKm, boolean blocked) {
            if (destination == null || destination.isBlank()) {
                throw new IllegalArgumentException("Destination station ID must not be null or blank.");
            }
            if (Double.isNaN(distanceKm) || Double.isInfinite(distanceKm) || distanceKm <= 0.0) {
                throw new IllegalArgumentException(
                        "Distance must be a finite number greater than 0, but was: " + distanceKm);
            }
            this.destination = destination;
            this.distanceKm = distanceKm;
            this.blocked = blocked;
        }

        /**
         * Returns the station this road leads to.
         *
         * <p><b>Preconditions:</b> none. <b>Postconditions:</b> the result is never null or blank.
         *
         * @return the destination station ID
         */
        public String getDestination() {
            return destination;
        }

        /**
         * Returns the length of this road.
         *
         * <p><b>Preconditions:</b> none. <b>Postconditions:</b> the result is finite and greater than 0.
         *
         * @return the road length in kilometres
         */
        public double getDistanceKm() {
            return distanceKm;
        }

        /**
         * Tells whether this road is currently blocked.
         *
         * <p><b>Preconditions:</b> none. <b>Postconditions:</b> the object is not modified.
         *
         * @return {@code true} if the road is blocked and must not be used for routing
         */
        public boolean isBlocked() {
            return blocked;
        }

        /**
         * Compares this road with another object for value equality.
         *
         * <p><b>Preconditions:</b> none. <b>Postconditions:</b> the result is {@code true} exactly
         * when {@code o} is a {@code RoadEdge} with the same destination, distance and blocked flag.
         *
         * @param o the object to compare with (may be null)
         * @return {@code true} if both roads have identical values
         */
        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (o == null || getClass() != o.getClass()) {
                return false;
            }
            RoadEdge that = (RoadEdge) o;
            return Double.compare(that.distanceKm, distanceKm) == 0
                    && blocked == that.blocked
                    && destination.equals(that.destination);
        }

        /**
         * Returns a hash code consistent with {@link #equals(Object)}.
         *
         * <p><b>Preconditions:</b> none. <b>Postconditions:</b> equal roads have equal hash codes.
         *
         * @return the hash code of this road
         */
        @Override
        public int hashCode() {
            return Objects.hash(destination, distanceKm, blocked);
        }

        /**
         * Returns a short human-readable description of this road.
         *
         * <p><b>Preconditions:</b> none. <b>Postconditions:</b> the result is never null.
         *
         * @return a string such as {@code RoadEdge{to='ST_02', km=3.5, blocked=false}}
         */
        @Override
        public String toString() {
            return "RoadEdge{to='" + destination + "', km=" + distanceKm + ", blocked=" + blocked + '}';
        }
    }

    private final Map<String, List<RoadEdge>> adjacencyList = new LinkedHashMap<>();

    /**
     * Adds a station to the graph if it is not already present. Adding an existing station is a
     * no-op, so its outgoing roads are preserved.
     *
     * <p><b>Preconditions:</b> {@code stationId} is non-null and non-blank.
     *
     * <p><b>Postconditions:</b> {@code hasStation(stationId)} is {@code true}; all previously
     * existing stations and roads are unchanged.
     *
     * @param stationId unique station identifier; must be non-null and non-blank
     * @throws IllegalArgumentException if {@code stationId} is null or blank
     */
    public void addStation(String stationId) {
        requireValidStationId(stationId, "Station ID");
        adjacencyList.putIfAbsent(stationId, new ArrayList<>());
    }

    /**
     * Adds a directed road from {@code from} to {@code to}, registering either station
     * automatically if it does not exist yet. Parallel roads between the same two stations and
     * self-loops are allowed.
     *
     * <p><b>Preconditions:</b> {@code from} and {@code to} are non-null and non-blank;
     * {@code distanceKm} is finite and strictly positive.
     *
     * <p><b>Postconditions:</b> both stations exist, and {@code getOutgoingRoads(from)} ends with a
     * road to {@code to} having the given distance and blocked flag. If this method throws, the graph
     * is left completely unchanged (no half-registered stations).
     *
     * @param from       origin station ID; must be non-null and non-blank
     * @param to         destination station ID; must be non-null and non-blank
     * @param distanceKm road length in kilometres; must be finite and strictly positive
     * @param blocked    whether this road segment is currently blocked
     * @throws IllegalArgumentException if {@code from} or {@code to} is null or blank, or if
     *                                  {@code distanceKm} is NaN, infinite or not positive
     */
    public void addRoad(String from, String to, double distanceKm, boolean blocked) {
        // Validate everything first so a failure cannot leave the graph half-modified.
        requireValidStationId(from, "Origin station ID");
        RoadEdge edge = new RoadEdge(to, distanceKm, blocked);
        addStation(from);
        addStation(to);
        adjacencyList.get(from).add(edge);
    }

    /**
     * Checks whether a station exists in this graph.
     *
     * <p><b>Preconditions:</b> none ({@code null} is accepted). <b>Postconditions:</b> the graph is
     * not modified.
     *
     * @param stationId the station identifier to look up (may be null)
     * @return {@code true} if the station exists; {@code false} if it is unknown or {@code null}
     */
    public boolean hasStation(String stationId) {
        return stationId != null && adjacencyList.containsKey(stationId);
    }

    /**
     * Returns an unmodifiable view of the roads that leave a station, in insertion order. Blocked
     * roads are included; callers decide whether to skip them.
     *
     * <p><b>Preconditions:</b> {@code stationId} exists in this graph.
     *
     * <p><b>Postconditions:</b> the result is non-null (empty if the station has no outgoing
     * roads) and any attempt to modify it throws {@link UnsupportedOperationException}. The view
     * reflects roads added to the graph later.
     *
     * @param stationId the origin station ID
     * @return an unmodifiable list of outgoing {@link RoadEdge} instances
     * @throws IllegalArgumentException if {@code stationId} is null or not in this graph
     */
    public List<RoadEdge> getOutgoingRoads(String stationId) {
        if (!hasStation(stationId)) {
            throw new IllegalArgumentException("Unknown station: " + stationId);
        }
        return Collections.unmodifiableList(adjacencyList.get(stationId));
    }

    /**
     * Returns an unmodifiable view of all station IDs in this graph, in insertion order.
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> the result is non-null and any attempt
     * to modify it throws {@link UnsupportedOperationException}. The view reflects stations added
     * later.
     *
     * @return an unmodifiable set of station IDs
     */
    public Set<String> getStations() {
        return Collections.unmodifiableSet(adjacencyList.keySet());
    }

    private static void requireValidStationId(String id, String label) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException(label + " must not be null or blank.");
        }
    }
}
