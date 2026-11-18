package io.disputeiq.gateway.domain;

/** Authenticated gateway session summary resolved from a verified JWT. */
public record GatewaySession(String subject, String tenantId, boolean virtualThreadsActive) {}
