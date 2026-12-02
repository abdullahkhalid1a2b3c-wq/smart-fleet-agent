package com.stace.concurrency;

import com.stace.model.FleetTelemetry;
import com.stace.model.PickupRequest;

import java.util.Objects;

/**
 * Immutable work unit pairing a {@link FleetTelemetry} snapshot with a {@link PickupRequest}
 * for asynchronous processing by {@link ZoneDispatchWorker}s.
 *
 * <p><b>Preconditions:</b>
 * <ul>
 *   <li>{@code telemetry} must not be null.</li>
 *   <li>{@code request} must not be null.</li>
 * </ul>
 *
 * <p><b>Postconditions:</b>
 * <ul>
 *   <li>Instances are strictly immutable and safe to share across threads without synchronization.</li>
 * </ul>
 */
public final class DispatchTask {
    private final FleetTelemetry telemetry;
    private final PickupRequest request;

    /**
     * Constructs an immutable DispatchTask.
     *
     * @param telemetry vehicle telemetry snapshot (non-null)
     * @param request   pickup request to dispatch (non-null)
     */
    public DispatchTask(FleetTelemetry telemetry, PickupRequest request) {
        if (telemetry == null) {
            throw new IllegalArgumentException("telemetry cannot be null");
        }
        if (request == null) {
            throw new IllegalArgumentException("request cannot be null");
        }
        this.telemetry = telemetry;
        this.request = request;
    }

    public FleetTelemetry getTelemetry() {
        return telemetry;
    }

    public PickupRequest getRequest() {
        return request;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DispatchTask that)) return false;
        return Objects.equals(telemetry, that.telemetry)
                && Objects.equals(request, that.request);
    }

    @Override
    public int hashCode() {
        return Objects.hash(telemetry, request);
    }

    @Override
    public String toString() {
        return "DispatchTask{vehicleId='" + telemetry.getVehicleId()
                + "', requestId='" + request.getRequestId() + "'}";
    }
}
