package io.disputeiq.gateway.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/** Downstream routing and throttling configuration for the DisputeIQ edge gateway. */
@ConfigurationProperties(prefix = "diq.gateway")
public record GatewayProperties(
        String disputeServiceUrl,
        String documentServiceUrl,
        String knowledgeServiceUrl,
        String agentServiceUrl,
        String notificationServiceUrl,
        String simulatorServiceUrl,
        String tenantServiceUrl,
        int rateLimitPerMinute) {

    @ConstructorBinding
    public GatewayProperties {
        disputeServiceUrl = defaultIfBlank(disputeServiceUrl, "http://localhost:8082");
        documentServiceUrl = defaultIfBlank(documentServiceUrl, "http://localhost:8083");
        knowledgeServiceUrl = defaultIfBlank(knowledgeServiceUrl, "http://localhost:8084");
        agentServiceUrl = defaultIfBlank(agentServiceUrl, "http://localhost:8085");
        notificationServiceUrl = defaultIfBlank(notificationServiceUrl, "http://localhost:8086");
        simulatorServiceUrl = defaultIfBlank(simulatorServiceUrl, "http://localhost:8087");
        tenantServiceUrl = defaultIfBlank(tenantServiceUrl, "http://localhost:8081");
        if (rateLimitPerMinute <= 0) {
            rateLimitPerMinute = 2400;
        }
    }

    public GatewayProperties(
            String disputeServiceUrl,
            String documentServiceUrl,
            String knowledgeServiceUrl,
            String agentServiceUrl,
            String notificationServiceUrl,
            String simulatorServiceUrl,
            int rateLimitPerMinute) {
        this(
                disputeServiceUrl,
                documentServiceUrl,
                knowledgeServiceUrl,
                agentServiceUrl,
                notificationServiceUrl,
                simulatorServiceUrl,
                null,
                rateLimitPerMinute);
    }

    private static String defaultIfBlank(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value;
    }
}
