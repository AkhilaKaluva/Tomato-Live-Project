package com.tomato.live.support;

import com.tomato.live.config.AppProperties;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class SupportService {
    private final SupportTools supportTools;
    private final AppProperties properties;
    private final RestClient restClient;

    public SupportService(SupportTools supportTools, AppProperties properties) {
        this.supportTools = supportTools;
        this.properties = properties;
        this.restClient = RestClient.create();
    }

    public SupportAnswer answerQuestion(UUID orderId, String question) {
        SupportTools.OrderSnapshotToolResult snapshot = supportTools.getOrderSnapshot(orderId);
        String groundedAnswer = buildGroundedAnswer(snapshot, question);

        if (properties.geminiApiKey() != null && !properties.geminiApiKey().isBlank()) {
            String llmAnswer = tryGeminiGroundedResponse(snapshot, question);
            if (llmAnswer != null && !llmAnswer.isBlank()) {
                groundedAnswer = llmAnswer;
            }
        }

        return new SupportAnswer(
                snapshot.orderId(),
                snapshot.status().name(),
                snapshot.delayReason(),
                snapshot.etaSeconds(),
                snapshot.riderId(),
                groundedAnswer,
                List.of("getOrderSnapshot", "classifyDelayReason")
        );
    }

    private String buildGroundedAnswer(SupportTools.OrderSnapshotToolResult s, String question) {
        StringBuilder sb = new StringBuilder();
        sb.append("Order ").append(s.orderId()).append(" is currently ").append(s.status()).append(". ");

        switch (s.status()) {
            case PLACED -> sb.append(s.paymentSucceeded()
                    ? "Payment succeeded and restaurant confirmation is pending."
                    : "Payment is still pending confirmation.");
            case ACCEPTED -> sb.append("The restaurant has accepted the order and is preparing your food.");
            case READY -> {
                if (s.riderId() != null) {
                    sb.append("Food is ready and rider ").append(s.riderId()).append(" is assigned");
                    if (s.etaSeconds() != null) {
                        sb.append(" (ETA ~").append(Math.max(1, s.etaSeconds() / 60)).append(" min)");
                    }
                    sb.append(".");
                } else {
                    sb.append("Food is ready and we are currently assigning a nearby rider.");
                }
            }
            case PICKED_UP -> {
                sb.append("Your rider ").append(s.riderId()).append(" has picked up the order and is on the way");
                if (s.etaSeconds() != null) {
                    sb.append(" (ETA ~").append(Math.max(1, s.etaSeconds() / 60)).append(" min)");
                }
                sb.append(".");
            }
            case DELIVERED -> sb.append("Your order has been delivered.");
            case CANCELLED -> sb.append("This order has been cancelled.");
        }

        if (s.delayReason() != DelayReason.ON_TIME && s.delayReason() != DelayReason.CANCELLED) {
            sb.append(" Delay classification: ").append(s.delayReason()).append(".");
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private String tryGeminiGroundedResponse(SupportTools.OrderSnapshotToolResult s, String question) {
        try {
            String prompt = """
                    You are Tomato Live customer support. Answer the user's question using ONLY the verified tool output below.
                    Never invent or guess any status, ETA, or rider detail not present in the tool output.
                    User question: %s
                    Verified tool output (getOrderSnapshot & classifyDelayReason):
                    order_id=%s, status=%s, payment_succeeded=%s, rider_id=%s, rider_lat=%s, rider_lng=%s, eta_seconds=%s, delay_reason=%s, expired_offers=%d
                    """.formatted(
                    question, s.orderId(), s.status(), s.paymentSucceeded(),
                    s.riderId(), s.riderLat(), s.riderLng(), s.etaSeconds(),
                    s.delayReason(), s.expiredOfferCount()
            );

            Map<String, Object> body = Map.of(
                    "contents", List.of(Map.of(
                            "parts", List.of(Map.of("text", prompt))
                    ))
            );

            Map<String, Object> response = restClient.post()
                    .uri("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=" + properties.geminiApiKey())
                    .body(body)
                    .retrieve()
                    .body(Map.class);

            if (response != null && response.get("candidates") instanceof List<?> candidates && !candidates.isEmpty()) {
                Map<String, Object> first = (Map<String, Object>) candidates.get(0);
                Map<String, Object> content = (Map<String, Object>) first.get("content");
                List<Map<String, Object>> parts = (List<Map<String, Object>>) content.get("parts");
                if (parts != null && !parts.isEmpty()) {
                    return String.valueOf(parts.get(0).get("text"));
                }
            }
        } catch (Exception ignored) {
            // Fall back to deterministic grounded answer
        }
        return null;
    }

    public record SupportAnswer(
            UUID orderId,
            String status,
            DelayReason delayReason,
            Integer etaSeconds,
            UUID riderId,
            String answer,
            List<String> toolsCalled
    ) {}
}
