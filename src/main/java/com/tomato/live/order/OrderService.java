package com.tomato.live.order;

import com.tomato.live.actor.Actor;
import com.tomato.live.actor.ActorRepository;
import com.tomato.live.common.ApiException;
import com.tomato.live.security.ActorPrincipal;
import com.tomato.live.security.Role;
import com.tomato.live.tracking.TrackingService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class OrderService {
    private final OrderRepository orderRepository;
    private final ActorRepository actorRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final TrackingService trackingService;

    public OrderService(OrderRepository orderRepository,
                        ActorRepository actorRepository,
                        ApplicationEventPublisher eventPublisher,
                        TrackingService trackingService) {
        this.orderRepository = orderRepository;
        this.actorRepository = actorRepository;
        this.eventPublisher = eventPublisher;
        this.trackingService = trackingService;
    }

    @Transactional
    public OrderDto createOrder(ActorPrincipal principal, String idempotencyKey, CreateOrderRequest req) {
        if (principal.role() != Role.CUSTOMER && principal.role() != Role.ADMIN) {
            throw ApiException.forbidden("Only customers or admins can place orders");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw ApiException.badRequest("Idempotency-Key header is required");
        }

        UUID customerId = principal.id();
        Optional<Order> existing = orderRepository.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey);
        if (existing.isPresent()) {
            return OrderDto.from(existing.get());
        }

        Actor restaurant = actorRepository.findById(req.restaurantId())
                .filter(a -> a.getRole() == Role.RESTAURANT)
                .orElseThrow(() -> ApiException.notFound("Restaurant not found: " + req.restaurantId()));

        double pickupLat = restaurant.getLat() != null ? restaurant.getLat() : 12.9716;
        double pickupLng = restaurant.getLng() != null ? restaurant.getLng() : 77.5946;
        double deliveryLat = req.resolvedDeliveryLat(pickupLat + 0.01);
        double deliveryLng = req.resolvedDeliveryLng(pickupLng + 0.01);
        BigDecimal total = req.total() != null ? req.total() : BigDecimal.valueOf(250.00);

        Order order = new Order(
                UUID.randomUUID(),
                customerId,
                restaurant.getId(),
                total,
                idempotencyKey,
                pickupLat,
                pickupLng,
                deliveryLat,
                deliveryLng
        );

        try {
            Order saved = orderRepository.saveAndFlush(order);
            return OrderDto.from(saved);
        } catch (DataIntegrityViolationException ex) {
            // Concurrent duplicate request with same Idempotency-Key
            return orderRepository.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey)
                    .map(OrderDto::from)
                    .orElseThrow(() -> ex);
        }
    }

    @Transactional(readOnly = true)
    public Order getOrderEntity(UUID orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> ApiException.notFound("Order not found: " + orderId));
    }

    @Transactional(readOnly = true)
    public OrderDto getOrder(UUID orderId, ActorPrincipal principal) {
        Order order = getOrderEntity(orderId);
        authorizeRead(order, principal);
        return OrderDto.from(order);
    }

    @Transactional
    public OrderDto transitionStatus(UUID orderId, OrderStatus targetStatus, ActorPrincipal principal) {
        Order order = getOrderEntity(orderId);
        OrderStatus current = order.getStatus();

        if (current == targetStatus) {
            return OrderDto.from(order);
        }
        if (!current.canTransitionTo(targetStatus)) {
            throw ApiException.conflict("Illegal state transition from " + current + " to " + targetStatus);
        }

        authorizeTransition(order, targetStatus, principal);

        Instant now = Instant.now();
        switch (targetStatus) {
            case ACCEPTED -> {
                if (!order.isPaymentSucceeded()) {
                    throw ApiException.conflict("Order cannot be accepted before payment succeeds");
                }
                order.setAcceptedAt(now);
            }
            case READY -> order.setReadyAt(now);
            case PICKED_UP -> {
                if (order.getRiderId() == null) {
                    throw ApiException.conflict("Order has no assigned rider");
                }
                order.setPickedUpAt(now);
            }
            case DELIVERED -> {
                order.setDeliveredAt(now);
                order.setEtaSeconds(0);
                if (order.getRiderId() != null) {
                    actorRepository.decrementActiveOrders(order.getRiderId());
                }
            }
            case CANCELLED -> {
                order.setCancelledAt(now);
                if (order.getRiderId() != null) {
                    actorRepository.decrementActiveOrders(order.getRiderId());
                }
            }
            case PLACED -> throw ApiException.conflict("Cannot transition back to PLACED");
        }

        order.setStatus(targetStatus);
        Order saved = orderRepository.save(order);

        if (targetStatus == OrderStatus.READY) {
            eventPublisher.publishEvent(new OrderReadyEvent(saved.getId()));
        } else if (targetStatus == OrderStatus.CANCELLED) {
            eventPublisher.publishEvent(new OrderCancelledEvent(saved.getId()));
        }

        trackingService.publishOrderUpdate(saved);
        return OrderDto.from(saved);
    }

    @Transactional
    public void handlePaymentSucceeded(UUID orderId) {
        Order order = getOrderEntity(orderId);
        if (order.isPaymentSucceeded() && order.getStatus() != OrderStatus.PLACED) {
            return;
        }
        order.setPaymentSucceeded(true);
        if (order.getStatus() == OrderStatus.PLACED) {
            order.setStatus(OrderStatus.ACCEPTED);
            order.setAcceptedAt(Instant.now());
        }
        Order saved = orderRepository.save(order);
        trackingService.publishOrderUpdate(saved);
    }

    private void authorizeRead(Order order, ActorPrincipal principal) {
        if (principal.role() == Role.ADMIN) {
            return;
        }
        boolean allowed = switch (principal.role()) {
            case CUSTOMER -> order.getCustomerId().equals(principal.id());
            case RESTAURANT -> order.getRestaurantId().equals(principal.id());
            case RIDER -> order.getRiderId() != null && order.getRiderId().equals(principal.id());
            case ADMIN -> true;
        };
        if (!allowed) {
            throw ApiException.forbidden("You do not have access to this order");
        }
    }

    private void authorizeTransition(Order order, OrderStatus target, ActorPrincipal principal) {
        if (principal.role() == Role.ADMIN) {
            return;
        }
        switch (target) {
            case ACCEPTED, READY -> {
                if (principal.role() != Role.RESTAURANT || !order.getRestaurantId().equals(principal.id())) {
                    throw ApiException.forbidden("Only the owning restaurant can mark order " + target);
                }
            }
            case PICKED_UP, DELIVERED -> {
                if (principal.role() != Role.RIDER || !principal.id().equals(order.getRiderId())) {
                    throw ApiException.forbidden("Only the assigned rider can mark order " + target);
                }
            }
            case CANCELLED -> {
                boolean isCustomer = principal.role() == Role.CUSTOMER && order.getCustomerId().equals(principal.id());
                boolean isRestaurant = principal.role() == Role.RESTAURANT && order.getRestaurantId().equals(principal.id());
                if (!isCustomer && !isRestaurant) {
                    throw ApiException.forbidden("Only the customer, restaurant, or admin can cancel");
                }
            }
            default -> throw ApiException.forbidden("Transition not allowed");
        }
    }

    public record OrderReadyEvent(UUID orderId) {}
    public record OrderCancelledEvent(UUID orderId) {}
}
