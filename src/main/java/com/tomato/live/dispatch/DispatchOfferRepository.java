package com.tomato.live.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface DispatchOfferRepository extends JpaRepository<DispatchOffer, UUID> {

    List<DispatchOffer> findByRiderIdAndStatusAndExpiresAtAfter(UUID riderId, OfferStatus status, Instant now);

    List<DispatchOffer> findByOrderId(UUID orderId);

    boolean existsByOrderIdAndStatusAndExpiresAtAfter(UUID orderId, OfferStatus status, Instant now);

    List<DispatchOffer> findByStatusAndExpiresAtBefore(OfferStatus status, Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DispatchOffer o SET o.status = 'CANCELLED' WHERE o.orderId = :orderId AND o.status = 'PENDING' AND o.id <> :acceptedOfferId")
    int cancelOtherPendingOffers(@Param("orderId") UUID orderId, @Param("acceptedOfferId") UUID acceptedOfferId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DispatchOffer o SET o.status = 'CANCELLED' WHERE o.orderId = :orderId AND o.status = 'PENDING'")
    int cancelAllPendingForOrder(@Param("orderId") UUID orderId);
}
