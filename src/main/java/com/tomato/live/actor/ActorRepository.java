package com.tomato.live.actor;

import com.tomato.live.security.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ActorRepository extends JpaRepository<Actor, UUID> {

    List<Actor> findByRole(Role role);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Actor a SET a.activeOrders = a.activeOrders + 1 WHERE a.id = :riderId AND a.role = 'RIDER' AND a.activeOrders < a.capacity")
    int incrementActiveOrdersIfCapacityAvailable(@Param("riderId") UUID riderId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Actor a SET a.activeOrders = CASE WHEN a.activeOrders > 0 THEN a.activeOrders - 1 ELSE 0 END WHERE a.id = :riderId AND a.role = 'RIDER'")
    int decrementActiveOrders(@Param("riderId") UUID riderId);
}
