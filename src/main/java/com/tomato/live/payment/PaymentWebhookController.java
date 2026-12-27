package com.tomato.live.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.common.ApiException;
import com.tomato.live.config.AppProperties;
import com.tomato.live.order.OrderService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/payments")
public class PaymentWebhookController {
    private static final long MAX_TIMESTAMP_DRIFT_SECONDS = 300;

    private final AppProperties properties;
    private final PaymentWebhookEventRepository eventRepository;
    private final OrderService orderService;
    private final ObjectMapper objectMapper;

    public PaymentWebhookController(AppProperties properties,
                                    PaymentWebhookEventRepository eventRepository,
                                    OrderService orderService,
                                    ObjectMapper objectMapper) {
        this.properties = properties;
        this.eventRepository = eventRepository;
        this.orderService = orderService;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/webhook")
    @Transactional
    public ResponseEntity<Map<String, Object>> handleWebhook(
            @RequestHeader(value = "X-Signature", required = false) String signatureHeader,
            @RequestBody String rawBody) {
        verifySignature(signatureHeader, rawBody);

        WebhookPayload payload;
        try {
            payload = objectMapper.readValue(rawBody, WebhookPayload.class);
        } catch (Exception e) {
            throw ApiException.badRequest("Invalid webhook JSON payload");
        }

        if (payload.id() == null || payload.id().isBlank() || payload.data() == null || payload.data().orderId() == null) {
            throw ApiException.badRequest("Webhook payload missing id or data.order_id");
        }

        if (eventRepository.existsById(payload.id())) {
            return ResponseEntity.ok(Map.of(
                    "status", "already_processed",
                    "event_id", payload.id()
            ));
        }

        try {
            eventRepository.saveAndFlush(new PaymentWebhookEvent(
                    payload.id(),
                    payload.type() != null ? payload.type() : "unknown",
                    payload.data().orderId(),
                    payload.data().amount()
            ));
        } catch (DataIntegrityViolationException ex) {
            return ResponseEntity.ok(Map.of(
                    "status", "already_processed",
                    "event_id", payload.id()
            ));
        }

        if ("payment.succeeded".equals(payload.type())) {
            orderService.handlePaymentSucceeded(payload.data().orderId());
        }

        return ResponseEntity.ok(Map.of(
                "status", "processed",
                "event_id", payload.id(),
                "order_id", payload.data().orderId()
        ));
    }

    private void verifySignature(String header, String rawBody) {
        if (header == null || header.isBlank()) {
            throw ApiException.unauthorized("Missing X-Signature header");
        }

        Long timestamp = null;
        String v1 = null;
        for (String part : header.split(",")) {
            String trimmed = part.trim();
            if (trimmed.startsWith("t=")) {
                try {
                    timestamp = Long.parseLong(trimmed.substring(2));
                } catch (NumberFormatException e) {
                    throw ApiException.unauthorized("Invalid signature timestamp");
                }
            } else if (trimmed.startsWith("v1=")) {
                v1 = trimmed.substring(3).trim().toLowerCase();
            }
        }

        if (timestamp == null || v1 == null || v1.isBlank()) {
            throw ApiException.unauthorized("Malformed X-Signature header");
        }

        long nowSeconds = Instant.now().getEpochSecond();
        if (Math.abs(nowSeconds - timestamp) > MAX_TIMESTAMP_DRIFT_SECONDS) {
            throw ApiException.unauthorized("Webhook timestamp outside replay tolerance window");
        }

        String signedPayload = timestamp + "." + rawBody;
        String expectedHex = computeHmacSha256Hex(properties.paymentWebhookSecret(), signedPayload);
        if (!MessageDigest.isEqual(
                expectedHex.getBytes(StandardCharsets.UTF_8),
                v1.getBytes(StandardCharsets.UTF_8))) {
            throw ApiException.unauthorized("Invalid webhook signature");
        }
    }

    private String computeHmacSha256Hex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(raw);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", e);
        }
    }

    public record WebhookPayload(
            String id,
            String type,
            WebhookData data
    ) {}

    public record WebhookData(
            @JsonProperty("order_id") UUID orderId,
            BigDecimal amount
    ) {}
}
