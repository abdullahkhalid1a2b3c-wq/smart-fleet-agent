package com.stace.model;

import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable DTO for dispatch logs.
 */
public final class DispatchLog {
    private final String logId;
    private final String vehicleId;
    private final String action;
    private final Instant timestamp;
    private final Map<String, String> metadata;

    public DispatchLog(String logId, String vehicleId, String action, Instant timestamp, Map<String, String> metadata) {
        if (logId == null || logId.isBlank()) throw new IllegalArgumentException("logId blank");
        if (vehicleId == null || vehicleId.isBlank()) throw new IllegalArgumentException("vId blank");
        if (action == null || action.isBlank()) throw new IllegalArgumentException("action blank");
        Objects.requireNonNull(timestamp);
        Objects.requireNonNull(metadata);

        Map<String, String> copy = new HashMap<>();
        for (Map.Entry<String, String> entry : metadata.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null || entry.getValue().isBlank())
                throw new IllegalArgumentException("metadata key/val cannot be blank");
            copy.put(entry.getKey(), entry.getValue());
        }
        this.logId = logId;
        this.vehicleId = vehicleId;
        this.action = action;
        this.timestamp = timestamp;
        this.metadata = Collections.unmodifiableMap(copy);
    }

    public String getLogId() { return logId; }
    public String getVehicleId() { return vehicleId; }
    public String getAction() { return action; }
    public Instant getTimestamp() { return timestamp; }
    public Map<String, String> getMetadata() { return metadata; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        DispatchLog that = (DispatchLog) o;
        return Objects.equals(logId, that.logId) && Objects.equals(vehicleId, that.vehicleId) &&
               Objects.equals(action, that.action) && Objects.equals(timestamp, that.timestamp) && Objects.equals(metadata, that.metadata);
    }

    @Override
    public int hashCode() {
        return Objects.hash(logId, vehicleId, action, timestamp, metadata);
    }

    @Override
    public String toString() {
        return "DispatchLog{" + "id='" + logId + '\'' + '}';
    }
}
