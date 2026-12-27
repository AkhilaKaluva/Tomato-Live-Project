package com.tomato.live.tracking;

import com.tomato.live.common.GeoUtils;
import com.tomato.live.location.RiderLocation;
import com.tomato.live.location.RiderLocationStore;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
public class TrackingService {
    private final ConcurrentHashMap<UUID, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final RiderLocationStore locationStore;

    public TrackingService(RiderLocationStore locationStore) {
        this.locationStore = locationStore;
    }

    public SseEmitter subscribe(Order order) {
        SseEmitter emitter = new SseEmitter(0L);
        CopyOnWriteArrayList<SseEmitter> list = emitters.computeIfAbsent(order.getId(), k -> new CopyOnWriteArrayList<>());
        list.add(emitter);

        Runnable cleanup = () -> {
            list.remove(emitter);
            if (list.isEmpty()) {
                emitters.remove(order.getId(), list);
            }
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(e -> cleanup.run());

        // Send initial snapshot immediately
        TrackingEvent snapshot = buildEvent(order, Instant.now());
        sendToEmitter(emitter, snapshot, list);
        return emitter;
    }

    public void publishOrderUpdate(Order order) {
        TrackingEvent event = buildEvent(order, Instant.now());
        broadcast(order.getId(), event);
    }

    public void publishRiderLocation(Order order, double lat, double lng, Instant now) {
        int eta = computeEtaSeconds(order, lat, lng);
        TrackingEvent event = new TrackingEvent(
                order.getId(),
                order.getStatus(),
                order.getRiderId(),
                lat,
                lng,
                eta,
                now
        );
        broadcast(order.getId(), event);
    }

    public int computeEtaSeconds(Order order, double riderLat, double riderLng) {
        if (order.getStatus() == OrderStatus.DELIVERED || order.getStatus() == OrderStatus.CANCELLED) {
            return 0;
        }
        if (order.getStatus() == OrderStatus.PICKED_UP) {
            double toCustomer = GeoUtils.distanceKm(riderLat, riderLng, order.getDeliveryLat(), order.getDeliveryLng());
            return GeoUtils.estimateEtaSeconds(toCustomer);
        }
        double toPickup = GeoUtils.distanceKm(riderLat, riderLng, order.getPickupLat(), order.getPickupLng());
        double pickupToDrop = GeoUtils.distanceKm(order.getPickupLat(), order.getPickupLng(),
                order.getDeliveryLat(), order.getDeliveryLng());
        return GeoUtils.estimateEtaSeconds(toPickup + pickupToDrop);
    }

    private TrackingEvent buildEvent(Order order, Instant now) {
        Double riderLat = null;
        Double riderLng = null;
        Integer eta = order.getEtaSeconds();

        if (order.getRiderId() != null) {
            RiderLocation loc = locationStore.getLocation(order.getRiderId(), now).orElse(null);
            if (loc != null) {
                riderLat = loc.lat();
                riderLng = loc.lng();
                eta = computeEtaSeconds(order, riderLat, riderLng);
            }
        }
        return new TrackingEvent(
                order.getId(),
                order.getStatus(),
                order.getRiderId(),
                riderLat,
                riderLng,
                eta,
                now
        );
    }

    private void broadcast(UUID orderId, TrackingEvent event) {
        List<SseEmitter> list = emitters.get(orderId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            sendToEmitter(emitter, event, list);
        }
    }

    private void sendToEmitter(SseEmitter emitter, TrackingEvent event, List<SseEmitter> list) {
        try {
            emitter.send(SseEmitter.event()
                    .name("tracking")
                    .data(event));
        } catch (IOException | IllegalStateException e) {
            list.remove(emitter);
            emitter.complete();
        }
    }
}
