package com.tomato.live.actor;

import com.tomato.live.security.Role;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "actors", indexes = {
        @Index(name = "idx_actors_role", columnList = "role")
})
public class Actor {
    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(nullable = false, length = 120)
    private String name;

    private Double lat;
    private Double lng;

    @Column(nullable = false)
    private int capacity = 2;

    @Column(name = "active_orders", nullable = false)
    private int activeOrders = 0;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Actor() {
    }

    public Actor(UUID id, Role role, String name, Double lat, Double lng, int capacity) {
        this.id = id;
        this.role = role;
        this.name = name;
        this.lat = lat;
        this.lng = lng;
        this.capacity = capacity;
        this.activeOrders = 0;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Role getRole() {
        return role;
    }

    public String getName() {
        return name;
    }

    public Double getLat() {
        return lat;
    }

    public Double getLng() {
        return lng;
    }

    public int getCapacity() {
        return capacity;
    }

    public int getActiveOrders() {
        return activeOrders;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
