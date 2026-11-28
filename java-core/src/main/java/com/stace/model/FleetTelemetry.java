package com.stace.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable DTO representing fleet vehicle telemetry.
 *
 * Preconditions:
 * - vehicleId must not be blank.
 * - latitude must be in range [-90, 90].
 * - longitude must be in range [-180, 180].
 * - batteryPercent must be in range [0, 100].
 * - activeOrderIds must not be null and contain no null/blank elements.
 *
 * Postconditions:
 * - Instances are immutable. All collections are deeply unmodifiable.
 */
public final class FleetTelemetry {
    private final String vehicleId;
    private final double latitude;
    private final double longitude;
    private final int batteryPercent;
    private final List<String> activeOrderIds;

    public FleetTelemetry(String vehicleId, double latitude, double longitude, int batteryPercent, List<String> activeOrderIds) {
        if (vehicleId == null || vehicleId.isBlank()) throw new IllegalArgumentException("vehicleId cannot be blank");
        if (latitude < -90 || latitude > 90) throw new IllegalArgumentException("latitude out of bounds");
        if (longitude < -180 || longitude > 180) throw new IllegalArgumentException("longitude out of bounds");
        if (batteryPercent < 0 || batteryPercent > 100) throw new IllegalArgumentException("batteryPercent out of bounds");
        Objects.requireNonNull(activeOrderIds, "activeOrderIds cannot be null");

        List<String> copy = new ArrayList<>();
        for (String id : activeOrderIds) {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("order ID cannot be null or blank");
            copy.add(id);
        }
        this.vehicleId = vehicleId;
        this.latitude = latitude;
        this.longitude = longitude;
        this.batteryPercent = batteryPercent;
        this.activeOrderIds = Collections.unmodifiableList(copy);
    }

    public String getVehicleId() { return vehicleId; }
    public double getLatitude() { return latitude; }
    public double getLongitude() { return longitude; }
    public int getBatteryPercent() { return batteryPercent; }
    public List<String> getActiveOrderIds() { return activeOrderIds; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        FleetTelemetry that = (FleetTelemetry) o;
        return Double.compare(that.latitude, latitude) == 0 &&
               Double.compare(that.longitude, longitude) == 0 &&
               batteryPercent == that.batteryPercent &&
               Objects.equals(vehicleId, that.vehicleId) &&
               Objects.equals(activeOrderIds, that.activeOrderIds);
    }

    @Override
    public int hashCode() {
        return Objects.hash(vehicleId, latitude, longitude, batteryPercent, activeOrderIds);
    }

    @Override
    public String toString() {
        return "FleetTelemetry{" + "vehicleId='" + vehicleId + '\'' + ", lat=" + latitude + ", lon=" + longitude + ", battery=" + batteryPercent + ", orders=" + activeOrderIds + '}';
    }
}
