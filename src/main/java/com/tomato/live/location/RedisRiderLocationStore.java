package com.tomato.live.location;

import com.tomato.live.config.AppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@ConditionalOnExpression("!'${REDIS_HOST:}'.isBlank()")
public class RedisRiderLocationStore implements RiderLocationStore {
    private static final String GEO_KEY = "riders:geo";
    private static final String SEEN_KEY_PREFIX = "riders:seen:";

    private final StringRedisTemplate redis;
    private final long offlineThresholdSeconds;

    public RedisRiderLocationStore(StringRedisTemplate redis, AppProperties properties) {
        this.redis = redis;
        this.offlineThresholdSeconds = properties.riderOfflineSeconds();
    }

    @Override
    public void updateLocation(UUID riderId, double lat, double lng, Instant now) {
        String id = riderId.toString();
        redis.opsForGeo().add(GEO_KEY, new Point(lng, lat), id);
        redis.opsForValue().set(
                SEEN_KEY_PREFIX + id,
                String.valueOf(now.toEpochMilli()),
                Duration.ofSeconds(offlineThresholdSeconds)
        );
    }

    @Override
    public Optional<RiderLocation> getLocation(UUID riderId, Instant now) {
        String id = riderId.toString();
        String seen = redis.opsForValue().get(SEEN_KEY_PREFIX + id);
        if (seen == null) {
            return Optional.empty();
        }
        List<Point> points = redis.opsForGeo().position(GEO_KEY, id);
        if (points == null || points.isEmpty() || points.get(0) == null) {
            return Optional.empty();
        }
        Point p = points.get(0);
        Instant lastSeen = Instant.ofEpochMilli(Long.parseLong(seen));
        if (lastSeen.plusSeconds(offlineThresholdSeconds).isBefore(now)) {
            return Optional.empty();
        }
        return Optional.of(new RiderLocation(riderId, p.getY(), p.getX(), lastSeen));
    }

    @Override
    public List<RiderDistance> findNearestOnlineRiders(double lat, double lng, double radiusKm, int limit, Instant now) {
        RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs
                .newGeoRadiusArgs()
                .includeDistance()
                .includeCoordinates()
                .sortAscending()
                .limit(limit * 3L);

        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redis.opsForGeo().radius(
                GEO_KEY,
                new Circle(new Point(lng, lat), new Distance(radiusKm, Metrics.KILOMETERS)),
                args
        );
        if (results == null) {
            return List.of();
        }

        List<RiderDistance> online = new ArrayList<>();
        for (var result : results) {
            String id = result.getContent().getName();
            String seen = redis.opsForValue().get(SEEN_KEY_PREFIX + id);
            if (seen == null) {
                redis.opsForGeo().remove(GEO_KEY, id);
                continue;
            }
            Instant lastSeen = Instant.ofEpochMilli(Long.parseLong(seen));
            if (lastSeen.plusSeconds(offlineThresholdSeconds).isBefore(now)) {
                continue;
            }
            Point p = result.getContent().getPoint();
            double distKm = result.getDistance().getValue();
            online.add(new RiderDistance(UUID.fromString(id), p.getY(), p.getX(), distKm, lastSeen));
            if (online.size() >= limit) {
                break;
            }
        }
        return online;
    }
}
