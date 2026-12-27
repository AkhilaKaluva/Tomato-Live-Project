package com.tomato.live.order;

import com.tomato.live.common.ApiException;
import com.tomato.live.security.ActorPrincipal;
import com.tomato.live.tracking.TrackingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    private final OrderService orderService;
    private final TrackingService trackingService;

    public OrderController(OrderService orderService, TrackingService trackingService) {
        this.orderService = orderService;
        this.trackingService = trackingService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrderDto createOrder(
            @AuthenticationPrincipal ActorPrincipal principal,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        return orderService.createOrder(principal, idempotencyKey, request);
    }

    @GetMapping("/{id}")
    public OrderDto getOrder(
            @PathVariable UUID id,
            @AuthenticationPrincipal ActorPrincipal principal) {
        return orderService.getOrder(id, principal);
    }

    @PostMapping("/{id}/status")
    public OrderDto updateStatus(
            @PathVariable UUID id,
            @AuthenticationPrincipal ActorPrincipal principal,
            @Valid @RequestBody UpdateStatusRequest request) {
        return orderService.transitionStatus(id, request.status(), principal);
    }

    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter trackOrder(
            @PathVariable UUID id,
            @AuthenticationPrincipal ActorPrincipal principal) {
        if (principal == null) {
            throw ApiException.unauthorized("Authentication required");
        }
        orderService.getOrder(id, principal);
        Order order = orderService.getOrderEntity(id);
        return trackingService.subscribe(order);
    }

    public record UpdateStatusRequest(@NotNull OrderStatus status) {}
}
