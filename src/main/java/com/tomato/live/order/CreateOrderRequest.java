package com.tomato.live.order;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

public record CreateOrderRequest(
        @NotNull @JsonAlias("restaurant_id") UUID restaurantId,
        @DecimalMin("0.01") BigDecimal total,
        @JsonAlias("delivery_lat") Double deliveryLat,
        @JsonAlias("delivery_lng") Double deliveryLng,
        Point delivery
) {
    public double resolvedDeliveryLat(double fallback) {
        if (deliveryLat != null) return deliveryLat;
        if (delivery != null && delivery.lat() != null) return delivery.lat();
        return fallback;
    }

    public double resolvedDeliveryLng(double fallback) {
        if (deliveryLng != null) return deliveryLng;
        if (delivery != null && delivery.lng() != null) return delivery.lng();
        return fallback;
    }

    public record Point(Double lat, Double lng) {}
}
