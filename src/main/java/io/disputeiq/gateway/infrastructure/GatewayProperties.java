package io.disputeiq.gateway.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Downstream routing and throttling configuration for the DisputeIQ edge gateway. */
@ConfigurationProperties(prefix = "diq.gateway")
public record GatewayProperties(
        String disputeServiceUrl,
        String documentServiceUrl,
        String knowledgeServiceUrl,
        String agentServiceUrl,
        String notificationServiceUrl,
        String simulatorServiceUrl,
        int rateLimitPerMinute) {

    public GatewayProperties {
        disputeServiceUrl = defaultIfBlank(disputeServiceUrl, "http://localhost:8082");
        documentServiceUrl = defaultIfBlank(documentServiceUrl, "http://localhost:8083");
        knowledgeServiceUrl = defaultIfBlank(knowledgeServiceUrl, "http://localhost:8084");
        agentServiceUrl = defaultIfBlank(agentServiceUrl, "http://localhost:8085");
        notificationServiceUrl = defaultIfBlank(notificationServiceUrl, "http://localhost:8086");
        simulatorServiceUrl = defaultIfBlank(simulatorServiceUrl, "http://localhost:8087");
        if (rateLimitPerMinute <= 0) {
            rateLimitPerMinute = 2400;
        }
    }

    private static String defaultIfBlank(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value;
    }
}
