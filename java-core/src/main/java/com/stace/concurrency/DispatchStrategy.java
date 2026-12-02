package com.stace.concurrency;

import com.stace.adt.VehicleState;
import com.stace.model.PickupRequest;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Decides which vehicle should serve a pickup request.
 *
 * <p>Implementations (for example a recursive detour router or the HTTP client to the Python MAPT
 * server) may be slow and may perform I/O. They receive <em>copies</em> of the vehicle states and
 * are always invoked by {@link ZoneDispatchWorker} <b>without any lock held</b>. Because the answer
 * is computed from a snapshot, it may be stale by the time it is applied; the caller therefore
 * validates and commits it atomically with
 * {@link ConcurrentFleetRepository#commitDispatch(String, String)}.
 *
 * <p>Implementations must be thread-safe (several workers may call them concurrently) and must not
 * keep references to the passed {@code candidates}.
 */
@FunctionalInterface
public interface DispatchStrategy {

    /**
     * Chooses a vehicle for a request.
     *
     * <p><b>Preconditions:</b> {@code candidates} and {@code request} are non-null.
     * <b>Postconditions:</b> if present, the result is the ID of one of the {@code candidates}.
     * Nothing is modified.
     *
     * @param candidates snapshot copies of the vehicles that may be used
     * @param request    the request to serve
     * @return the chosen vehicle ID, or empty if no candidate is suitable
     */
    Optional<String> chooseVehicle(List<VehicleState> candidates, PickupRequest request);

    /**
     * Default strategy: among vehicles with spare capacity, pick the one with the most spare
     * capacity, then the highest battery, then the smallest vehicle ID (deterministic).
     *
     * <p><b>Preconditions:</b> none. <b>Postconditions:</b> the returned strategy is stateless and
     * thread-safe.
     *
     * @return the default strategy
     */
    static DispatchStrategy mostSpareCapacity() {
        Comparator<VehicleState> best = Comparator
                .comparingInt(VehicleState::getRemainingCapacity)
                .thenComparingDouble(VehicleState::getBatteryPercent)
                .thenComparing(VehicleState::getVehicleId, Comparator.reverseOrder());
        return (candidates, request) -> candidates.stream()
                .filter(v -> v.getRemainingCapacity() > 0)
                .max(best)
                .map(VehicleState::getVehicleId);
    }
}
