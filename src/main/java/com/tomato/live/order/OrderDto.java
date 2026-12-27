package com.tomato.live.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderDto(
        UUID id,
        UUID customerId,
        UUID restaurantId,
        UUID riderId,
        OrderStatus status,
        boolean paymentSucceeded,
        BigDecimal total,
        double pickupLat,
        double pickupLng,
        double deliveryLat,
        double deliveryLng,
        Integer etaSeconds,
        Instant placedAt,
        Instant acceptedAt,
        Instant readyAt,
        Instant assignedAt,
        Instant pickedUpAt,
        Instant deliveredAt,
        Instant cancelledAt
) {
    public static OrderDto from(Order o) {
        return new OrderDto(
                o.getId(),
                o.getCustomerId(),
                o.getRestaurantId(),
                o.getRiderId(),
                o.getStatus(),
                o.isPaymentSucceeded(),
                o.getTotal(),
                o.getPickupLat(),
                o.getPickupLng(),
                o.getDeliveryLat(),
                o.getDeliveryLng(),
                o.getEtaSeconds(),
                o.getPlacedAt(),
                o.getAcceptedAt(),
                o.getReadyAt(),
                o.getAssignedAt(),
                o.getPickedUpAt(),
                o.getDeliveredAt(),
                o.getCancelledAt()
        );
    }
}
