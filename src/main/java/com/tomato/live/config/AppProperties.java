package com.tomato.live.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        String jwtSecret,
        long jwtExpirationMs,
        String paymentWebhookSecret,
        boolean evalEnabled,
        int offerTimeoutSeconds,
        int riderOfflineSeconds,
        double searchRadiusKm,
        int rateLimitPerMinute,
        String geminiApiKey
) {
}
