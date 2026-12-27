package com.tomato.live.location;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiderLocationStore {
    void updateLocation(UUID riderId, double lat, double lng, Instant now);

    Optional<RiderLocation> getLocation(UUID riderId, Instant now);

    List<RiderDistance> findNearestOnlineRiders(double lat, double lng, double radiusKm, int limit, Instant now);

    record RiderDistance(UUID riderId, double lat, double lng, double distanceKm, Instant lastSeenAt) {}
}
