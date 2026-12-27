package com.tomato.live.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_webhook_events")
public class PaymentWebhookEvent {
    @Id
    @Column(length = 128)
    private String id;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    protected PaymentWebhookEvent() {
    }

    public PaymentWebhookEvent(String id, String eventType, UUID orderId, BigDecimal amount) {
        this.id = id;
        this.eventType = eventType;
        this.orderId = orderId;
        this.amount = amount;
        this.processedAt = Instant.now();
    }

    public String getId() { return id; }
    public String getEventType() { return eventType; }
    public UUID getOrderId() { return orderId; }
    public BigDecimal getAmount() { return amount; }
    public Instant getProcessedAt() { return processedAt; }
}
