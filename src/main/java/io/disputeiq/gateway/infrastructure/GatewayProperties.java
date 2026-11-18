package io.disputeiq.gateway.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Downstream routing and throttling configuration for the DisputeIQ edge gateway. */
@ConfigurationProperties(prefix = "diq.gateway")
public record GatewayProperties(String disputeServiceUrl, int rateLimitPerMinute) {

    public GatewayProperties {
        if (disputeServiceUrl == null || disputeServiceUrl.isBlank()) {
            disputeServiceUrl = "http://localhost:8082";
        }
        if (rateLimitPerMinute <= 0) {
            rateLimitPerMinute = 600;
        }
    }
}
