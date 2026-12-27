package com.tomato.live.order;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    Optional<Order> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    List<Order> findByStatusAndRiderIdIsNull(OrderStatus status);

    List<Order> findByRiderIdAndStatusIn(UUID riderId, Collection<OrderStatus> statuses);

    long countByStatusAndRiderIdIsNull(OrderStatus status);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Order o SET o.riderId = :riderId, o.assignedAt = :now, o.etaSeconds = :etaSeconds, o.version = o.version + 1 " +
            "WHERE o.id = :orderId AND o.status = 'READY' AND o.riderId IS NULL")
    int assignRiderAtomically(@Param("orderId") UUID orderId,
                              @Param("riderId") UUID riderId,
                              @Param("now") Instant now,
                              @Param("etaSeconds") Integer etaSeconds);
}
