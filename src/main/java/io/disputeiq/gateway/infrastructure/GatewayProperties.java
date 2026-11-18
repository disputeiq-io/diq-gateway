package io.disputeiq.gateway.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Downstream routing targets for the DisputeIQ edge gateway. */
@ConfigurationProperties(prefix = "diq.gateway")
public record GatewayProperties(String disputeServiceUrl) {

    public GatewayProperties {
        if (disputeServiceUrl == null || disputeServiceUrl.isBlank()) {
            disputeServiceUrl = "http://localhost:8082";
        }
    }
}
