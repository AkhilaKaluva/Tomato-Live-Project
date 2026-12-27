package com.tomato.live.tracking;

import com.tomato.live.order.OrderStatus;

import java.time.Instant;
import java.util.UUID;

public record TrackingEvent(
        UUID orderId,
        OrderStatus status,
        UUID riderId,
        Double riderLat,
        Double riderLng,
        Integer etaSeconds,
        Instant timestamp
) {
}
