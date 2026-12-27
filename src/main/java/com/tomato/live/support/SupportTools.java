package com.tomato.live.support;

import com.tomato.live.common.ApiException;
import com.tomato.live.dispatch.DispatchOffer;
import com.tomato.live.dispatch.DispatchOfferRepository;
import com.tomato.live.dispatch.OfferStatus;
import com.tomato.live.location.RiderLocation;
import com.tomato.live.location.RiderLocationStore;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.tracking.TrackingService;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
public class SupportTools {
    private final OrderRepository orderRepository;
    private final DispatchOfferRepository offerRepository;
    private final RiderLocationStore locationStore;
    private final TrackingService trackingService;

    public SupportTools(OrderRepository orderRepository,
                        DispatchOfferRepository offerRepository,
                        RiderLocationStore locationStore,
                        TrackingService trackingService) {
        this.orderRepository = orderRepository;
        this.offerRepository = offerRepository;
        this.locationStore = locationStore;
        this.trackingService = trackingService;
    }

    public OrderSnapshotToolResult getOrderSnapshot(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> ApiException.notFound("Order not found: " + orderId));

        Instant now = Instant.now();
        RiderLocation riderLoc = order.getRiderId() != null
                ? locationStore.getLocation(order.getRiderId(), now).orElse(null)
                : null;

        Integer eta = order.getEtaSeconds();
        if (riderLoc != null) {
            eta = trackingService.computeEtaSeconds(order, riderLoc.lat(), riderLoc.lng());
        }

        List<DispatchOffer> offers = offerRepository.findByOrderId(orderId);
        long expiredOffers = offers.stream().filter(o -> o.getStatus() == OfferStatus.EXPIRED).count();
        long pendingOffers = offers.stream().filter(o -> o.getStatus() == OfferStatus.PENDING).count();

        DelayReason delayReason = classifyDelayReason(order, expiredOffers, now);

        return new OrderSnapshotToolResult(
                order.getId(),
                order.getStatus(),
                order.isPaymentSucceeded(),
                order.getRiderId(),
                riderLoc != null ? riderLoc.lat() : null,
                riderLoc != null ? riderLoc.lng() : null,
                eta,
                delayReason,
                expiredOffers,
                pendingOffers,
                order.getPlacedAt(),
                order.getAcceptedAt(),
                order.getReadyAt(),
                order.getAssignedAt(),
                order.getPickedUpAt(),
                order.getDeliveredAt()
        );
    }

    public DelayReason classifyDelayReason(Order order, long expiredOffers, Instant now) {
        if (order.getStatus() == OrderStatus.CANCELLED) {
            return DelayReason.CANCELLED;
        }
        if (order.getStatus() == OrderStatus.PLACED && !order.isPaymentSucceeded()) {
            return DelayReason.PAYMENT_PENDING;
        }
        if (order.getStatus() == OrderStatus.ACCEPTED && order.getAcceptedAt() != null
                && Duration.between(order.getAcceptedAt(), now).toMinutes() >= 15) {
            return DelayReason.PREP_DELAY;
        }
        if (order.getStatus() == OrderStatus.READY && order.getRiderId() == null) {
            if (expiredOffers > 0) {
                return DelayReason.RIDER_OFFER_TIMEOUT;
            }
            if (order.getReadyAt() != null && Duration.between(order.getReadyAt(), now).toSeconds() >= 30) {
                return DelayReason.NO_RIDER_AVAILABLE;
            }
        }
        if (order.getStatus() == OrderStatus.PICKED_UP && order.getPickedUpAt() != null
                && Duration.between(order.getPickedUpAt(), now).toMinutes() >= 25) {
            return DelayReason.TRANSIT_DELAY;
        }
        return DelayReason.ON_TIME;
    }

    public record OrderSnapshotToolResult(
            UUID orderId,
            OrderStatus status,
            boolean paymentSucceeded,
            UUID riderId,
            Double riderLat,
            Double riderLng,
            Integer etaSeconds,
            DelayReason delayReason,
            long expiredOfferCount,
            long pendingOfferCount,
            Instant placedAt,
            Instant acceptedAt,
            Instant readyAt,
            Instant assignedAt,
            Instant pickedUpAt,
            Instant deliveredAt
    ) {}
}
