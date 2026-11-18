package io.disputeiq.gateway.application;

/** Port for forwarding tenant-authenticated dispute API calls to {@code diq-dispute-service}. */
public interface DisputeBackendPort {

    BackendResponse listDisputes(String traceparent);

    BackendResponse fileDispute(String requestBody, String idempotencyKey, String traceparent);

    record BackendResponse(int statusCode, String contentType, String body) {}
}
