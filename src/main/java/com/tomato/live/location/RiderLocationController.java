package com.tomato.live.location;

import com.tomato.live.actor.Actor;
import com.tomato.live.actor.ActorRepository;
import com.tomato.live.common.ApiException;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.security.ActorPrincipal;
import com.tomato.live.security.Role;
import com.tomato.live.tracking.TrackingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
public class RiderLocationController {
    private final RiderLocationStore locationStore;
    private final ActorRepository actorRepository;
    private final OrderRepository orderRepository;
    private final TrackingService trackingService;

    public RiderLocationController(RiderLocationStore locationStore,
                                   ActorRepository actorRepository,
                                   OrderRepository orderRepository,
                                   TrackingService trackingService) {
        this.locationStore = locationStore;
        this.actorRepository = actorRepository;
        this.orderRepository = orderRepository;
        this.trackingService = trackingService;
    }

    @PostMapping("/{id}/location")
    public LocationAck updateLocation(
            @PathVariable UUID id,
            @AuthenticationPrincipal ActorPrincipal principal,
            @Valid @RequestBody LocationPingRequest request) {
        if (principal.role() != Role.ADMIN && (principal.role() != Role.RIDER || !principal.id().equals(id))) {
            throw ApiException.forbidden("Riders can only update their own location");
        }
        Actor rider = actorRepository.findById(id)
                .filter(a -> a.getRole() == Role.RIDER)
                .orElseThrow(() -> ApiException.notFound("Rider not found: " + id));

        Instant now = Instant.now();
        locationStore.updateLocation(rider.getId(), request.lat(), request.lng(), now);

        List<Order> activeOrders = orderRepository.findByRiderIdAndStatusIn(
                rider.getId(), List.of(OrderStatus.READY, OrderStatus.PICKED_UP));
        for (Order order : activeOrders) {
            trackingService.publishRiderLocation(order, request.lat(), request.lng(), now);
        }

        return new LocationAck(rider.getId(), request.lat(), request.lng(), now);
    }

    public record LocationPingRequest(
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double lng
    ) {}

    public record LocationAck(UUID riderId, double lat, double lng, Instant timestamp) {}
}
