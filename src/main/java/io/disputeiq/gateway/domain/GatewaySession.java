package io.disputeiq.gateway.domain;

import java.util.List;

/** Authenticated gateway session summary resolved from a verified JWT. */
public record GatewaySession(
        String subject, String tenantId, boolean virtualThreadsActive, List<String> roles) {

    public GatewaySession {
        roles = roles == null ? List.of() : List.copyOf(roles);
    }
}
