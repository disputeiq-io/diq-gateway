package io.disputeiq.gateway.application;

/** Port for forwarding tenant-authenticated dispute API calls to {@code diq-dispute-service}. */
public interface DisputeBackendPort {

    BackendResponse listDisputes(String queryString, String traceparent);

    BackendResponse getDispute(String caseId, String traceparent);

    BackendResponse listCaseEvents(String caseId, String traceparent);

    BackendResponse fileDispute(String requestBody, String idempotencyKey, String traceparent);

    BackendResponse transitionState(String caseId, String requestBody, String traceparent);

    BackendResponse getAnalytics(String traceparent);

    BackendResponse bulkTransition(String requestBody, String traceparent);

    BackendResponse deleteTestData(String traceparent);

    record BackendResponse(int statusCode, String contentType, String body) {}
}
