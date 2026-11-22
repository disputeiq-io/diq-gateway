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
        int rateLimitPerMinute) {

    public GatewayProperties {
        if (disputeServiceUrl == null || disputeServiceUrl.isBlank()) {
            disputeServiceUrl = "http://localhost:8082";
        }
        if (documentServiceUrl == null || documentServiceUrl.isBlank()) {
            documentServiceUrl = "http://localhost:8083";
        }
        if (knowledgeServiceUrl == null || knowledgeServiceUrl.isBlank()) {
            knowledgeServiceUrl = "http://localhost:8084";
        }
        if (agentServiceUrl == null || agentServiceUrl.isBlank()) {
            agentServiceUrl = "http://localhost:8085";
        }
        if (notificationServiceUrl == null || notificationServiceUrl.isBlank()) {
            notificationServiceUrl = "http://localhost:8086";
        }
        if (rateLimitPerMinute <= 0) {
            rateLimitPerMinute = 600;
        }
    }
}
