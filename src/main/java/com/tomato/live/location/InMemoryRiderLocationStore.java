package com.tomato.live.location;

import com.tomato.live.common.GeoUtils;
import com.tomato.live.config.AppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnExpression("'${REDIS_HOST:}'.isBlank()")
public class InMemoryRiderLocationStore implements RiderLocationStore {
    private final ConcurrentHashMap<UUID, RiderLocation> locations = new ConcurrentHashMap<>();
    private final long offlineThresholdSeconds;

    public InMemoryRiderLocationStore(AppProperties properties) {
        this.offlineThresholdSeconds = properties.riderOfflineSeconds();
    }

    @Override
    public void updateLocation(UUID riderId, double lat, double lng, Instant now) {
        locations.put(riderId, new RiderLocation(riderId, lat, lng, now));
    }

    @Override
    public Optional<RiderLocation> getLocation(UUID riderId, Instant now) {
        RiderLocation loc = locations.get(riderId);
        if (loc == null || isOffline(loc, now)) {
            return Optional.empty();
        }
        return Optional.of(loc);
    }

    @Override
    public List<RiderDistance> findNearestOnlineRiders(double lat, double lng, double radiusKm, int limit, Instant now) {
        return locations.values().stream()
                .filter(loc -> !isOffline(loc, now))
                .map(loc -> new RiderDistance(
                        loc.riderId(),
                        loc.lat(),
                        loc.lng(),
                        GeoUtils.distanceKm(lat, lng, loc.lat(), loc.lng()),
                        loc.lastSeenAt()
                ))
                .filter(rd -> rd.distanceKm() <= radiusKm)
                .sorted(Comparator.comparingDouble(RiderDistance::distanceKm))
                .limit(limit)
                .toList();
    }

    private boolean isOffline(RiderLocation loc, Instant now) {
        return loc.lastSeenAt().plusSeconds(offlineThresholdSeconds).isBefore(now);
    }
}
