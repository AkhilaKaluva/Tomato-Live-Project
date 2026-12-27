package com.tomato.live.dispatch;

import com.tomato.live.actor.Actor;
import com.tomato.live.actor.ActorRepository;
import com.tomato.live.common.ApiException;
import com.tomato.live.common.GeoUtils;
import com.tomato.live.config.AppProperties;
import com.tomato.live.location.RiderLocationStore;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderDto;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.security.ActorPrincipal;
import com.tomato.live.security.Role;
import com.tomato.live.tracking.TrackingService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class DispatchService {
    private final OrderRepository orderRepository;
    private final ActorRepository actorRepository;
    private final DispatchOfferRepository offerRepository;
    private final RiderLocationStore locationStore;
    private final TrackingService trackingService;
    private final AppProperties properties;

    public DispatchService(OrderRepository orderRepository,
                           ActorRepository actorRepository,
                           DispatchOfferRepository offerRepository,
                           RiderLocationStore locationStore,
                           TrackingService trackingService,
                           AppProperties properties) {
        this.orderRepository = orderRepository;
        this.actorRepository = actorRepository;
        this.offerRepository = offerRepository;
        this.locationStore = locationStore;
        this.trackingService = trackingService;
        this.properties = properties;
    }

    @Transactional
    public void offerNextRider(UUID orderId) {
        Optional<Order> optOrder = orderRepository.findById(orderId);
        if (optOrder.isEmpty()) {
            return;
        }
        Order order = optOrder.get();
        if (order.getStatus() != OrderStatus.READY || order.getRiderId() != null) {
            return;
        }

        Instant now = Instant.now();
        if (offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(orderId, OfferStatus.PENDING, now)) {
            return;
        }

        Set<UUID> alreadyOfferedRiders = offerRepository.findByOrderId(orderId).stream()
                .map(DispatchOffer::getRiderId)
                .collect(Collectors.toSet());

        // Surge-aware radius: expand search radius when backlog is high
        long unassignedReadyCount = orderRepository.countByStatusAndRiderIdIsNull(OrderStatus.READY);
        double radiusKm = unassignedReadyCount > 10
                ? properties.searchRadiusKm() * 2.5
                : properties.searchRadiusKm();

        List<RiderLocationStore.RiderDistance> nearby = locationStore.findNearestOnlineRiders(
                order.getPickupLat(), order.getPickupLng(), radiusKm, 100, now);

        if (nearby.isEmpty()) {
            return;
        }

        Map<UUID, Actor> riderMap = actorRepository.findAllById(
                        nearby.stream().map(RiderLocationStore.RiderDistance::riderId).toList())
                .stream()
                .collect(Collectors.toMap(Actor::getId, a -> a));

        // Score candidates: nearest available rider not yet offered, with route-batching bonus
        Optional<RiderLocationStore.RiderDistance> best = nearby.stream()
                .filter(rd -> !alreadyOfferedRiders.contains(rd.riderId()))
                .filter(rd -> isEligibleRider(riderMap.get(rd.riderId())))
                .min(Comparator.comparingDouble(rd -> scoreCandidate(rd, riderMap.get(rd.riderId()), order)));

        // If all nearby riders were already offered and timed out, allow a fresh round
        if (best.isEmpty()) {
            best = nearby.stream()
                    .filter(rd -> isEligibleRider(riderMap.get(rd.riderId())))
                    .min(Comparator.comparingDouble(rd -> scoreCandidate(rd, riderMap.get(rd.riderId()), order)));
        }

        if (best.isEmpty()) {
            return;
        }

        UUID chosenRiderId = best.get().riderId();
        DispatchOffer offer = new DispatchOffer(
                UUID.randomUUID(),
                orderId,
                chosenRiderId,
                now,
                now.plusSeconds(properties.offerTimeoutSeconds())
        );
        offerRepository.save(offer);
    }

    private boolean isEligibleRider(Actor rider) {
        return rider != null && rider.getRole() == Role.RIDER && rider.getActiveOrders() < rider.getCapacity();
    }

    private double scoreCandidate(RiderLocationStore.RiderDistance rd, Actor rider, Order newOrder) {
        double score = rd.distanceKm();
        if (rider.getActiveOrders() > 0) {
            // Route batching: check if rider's active order delivery is near the new order's delivery/pickup
            List<Order> active = orderRepository.findByRiderIdAndStatusIn(
                    rider.getId(), List.of(OrderStatus.READY, OrderStatus.PICKED_UP));
            for (Order existing : active) {
                double dropDistance = GeoUtils.distanceKm(
                        existing.getDeliveryLat(), existing.getDeliveryLng(),
                        newOrder.getDeliveryLat(), newOrder.getDeliveryLng());
                if (dropDistance < 2.0) {
                    score -= 0.5; // Prefer batching on the same route
                }
            }
        }
        return score;
    }

    @Transactional
    public OrderDto acceptOffer(UUID riderId, UUID offerId, ActorPrincipal principal) {
        if (principal.role() != Role.ADMIN && (principal.role() != Role.RIDER || !principal.id().equals(riderId))) {
            throw ApiException.forbidden("Only the target rider or admin can accept this offer");
        }

        DispatchOffer offer = offerRepository.findById(offerId)
                .orElseThrow(() -> ApiException.notFound("Offer not found: " + offerId));

        if (!offer.getRiderId().equals(riderId)) {
            throw ApiException.forbidden("Offer does not belong to rider " + riderId);
        }

        Instant now = Instant.now();
        if (offer.getStatus() == OfferStatus.EXPIRED || offer.getExpiresAt().isBefore(now)) {
            if (offer.getStatus() == OfferStatus.PENDING) {
                offer.setStatus(OfferStatus.EXPIRED);
                offerRepository.save(offer);
            }
            throw ApiException.gone("Offer has expired");
        }

        if (offer.getStatus() != OfferStatus.PENDING) {
            throw ApiException.conflict("Offer is no longer pending (status=" + offer.getStatus() + ")");
        }

        Order order = orderRepository.findById(offer.getOrderId())
                .orElseThrow(() -> ApiException.notFound("Order not found: " + offer.getOrderId()));

        int etaSeconds = locationStore.getLocation(riderId, now)
                .map(loc -> trackingService.computeEtaSeconds(order, loc.lat(), loc.lng()))
                .orElse(GeoUtils.estimateEtaSeconds(
                        GeoUtils.distanceKm(order.getPickupLat(), order.getPickupLng(),
                                order.getDeliveryLat(), order.getDeliveryLng())));

        int orderUpdated = orderRepository.assignRiderAtomically(order.getId(), riderId, now, etaSeconds);
        if (orderUpdated == 0) {
            offer.setStatus(OfferStatus.CANCELLED);
            offerRepository.save(offer);
            throw ApiException.conflict("Order was already assigned or is no longer READY");
        }

        int riderUpdated = actorRepository.incrementActiveOrdersIfCapacityAvailable(riderId);
        if (riderUpdated == 0) {
            throw ApiException.conflict("Rider has reached maximum capacity");
        }

        offer.setStatus(OfferStatus.ACCEPTED);
        offerRepository.save(offer);
        offerRepository.cancelOtherPendingOffers(order.getId(), offer.getId());

        Order assigned = orderRepository.findById(order.getId()).orElseThrow();
        trackingService.publishOrderUpdate(assigned);
        return OrderDto.from(assigned);
    }

    @Transactional(readOnly = true)
    public List<OfferDto> getActiveOffers(UUID riderId, ActorPrincipal principal) {
        if (principal.role() != Role.ADMIN && (principal.role() != Role.RIDER || !principal.id().equals(riderId))) {
            throw ApiException.forbidden("Riders can only view their own offers");
        }
        return offerRepository.findByRiderIdAndStatusAndExpiresAtAfter(riderId, OfferStatus.PENDING, Instant.now())
                .stream()
                .map(o -> new OfferDto(o.getId(), o.getOrderId()))
                .toList();
    }

    public record OfferDto(
            @com.fasterxml.jackson.annotation.JsonProperty("offer_id") UUID offerId,
            @com.fasterxml.jackson.annotation.JsonProperty("order_id") UUID orderId
    ) {}
}
