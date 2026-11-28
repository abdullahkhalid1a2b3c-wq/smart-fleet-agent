package com.stace.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable DTO representing a pickup request.
 *
 * Preconditions:
 * - requestId must not be blank.
 * - Latitudes/longitudes in range.
 * - priority in range [1, 5].
 * - createdAt must not be null.
 */
public final class PickupRequest {
    private final String requestId;
    private final double pickupLat, pickupLon, dropoffLat, dropoffLon;
    private final int priority;
    private final Instant createdAt;

    public PickupRequest(String requestId, double pickupLat, double pickupLon, double dropoffLat, double dropoffLon, int priority, Instant createdAt) {
        if (requestId == null || requestId.isBlank()) throw new IllegalArgumentException("requestId blank");
        if (pickupLat < -90 || pickupLat > 90) throw new IllegalArgumentException("pLat invalid");
        if (dropoffLat < -90 || dropoffLat > 90) throw new IllegalArgumentException("dLat invalid");
        if (pickupLon < -180 || pickupLon > 180) throw new IllegalArgumentException("pLon invalid");
        if (dropoffLon < -180 || dropoffLon > 180) throw new IllegalArgumentException("dLon invalid");
        if (priority < 1 || priority > 5) throw new IllegalArgumentException("priority invalid");
        this.requestId = requestId;
        this.pickupLat = pickupLat;
        this.pickupLon = pickupLon;
        this.dropoffLat = dropoffLat;
        this.dropoffLon = dropoffLon;
        this.priority = priority;
        this.createdAt = Objects.requireNonNull(createdAt);
    }

    public String getRequestId() { return requestId; }
    public double getPickupLat() { return pickupLat; }
    public double getPickupLon() { return pickupLon; }
    public double getDropoffLat() { return dropoffLat; }
    public double getDropoffLon() { return dropoffLon; }
    public int getPriority() { return priority; }
    public Instant getCreatedAt() { return createdAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        PickupRequest that = (PickupRequest) o;
        return Double.compare(that.pickupLat, pickupLat) == 0 && Double.compare(that.pickupLon, pickupLon) == 0 &&
               Double.compare(that.dropoffLat, dropoffLat) == 0 && Double.compare(that.dropoffLon, dropoffLon) == 0 &&
               priority == that.priority && Objects.equals(requestId, that.requestId) && Objects.equals(createdAt, that.createdAt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(requestId, pickupLat, pickupLon, dropoffLat, dropoffLon, priority, createdAt);
    }

    @Override
    public String toString() {
        return "PickupRequest{" + "id='" + requestId + '\'' + ", priority=" + priority + '}';
    }
}
