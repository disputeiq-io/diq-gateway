package io.disputeiq.gateway.infrastructure;

import io.disputeiq.gateway.application.DisputeBackendPort;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.web.CorrelationHeaders;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Virtual-thread blocking {@link RestClient} adapter calling {@code diq-dispute-service}. */
@Component
public class RestClientDisputeBackend implements DisputeBackendPort {

    private final RestClient restClient;
    private final String disputeBaseUrl;

    public RestClientDisputeBackend(GatewayProperties properties, RestClient.Builder builder) {
        this.restClient = builder.baseUrl(properties.disputeServiceUrl()).build();
        this.disputeBaseUrl = stripTrailingSlash(properties.disputeServiceUrl());
    }

    @Override
    public BackendResponse listDisputes(String queryString, String traceparent) {
        String verifiedTenant = TenantContext.require().toString();
        URI targetUri =
                URI.create(
                        disputeBaseUrl
                                + "/api/v1/disputes"
                                + (queryString != null && !queryString.isBlank()
                                        ? "?" + queryString
                                        : ""));
        return restClient
                .get()
                .uri(targetUri)
                .headers(
                        headers -> {
                            headers.set(CorrelationHeaders.TENANT_ID, verifiedTenant);
                            addIfPresent(headers, CorrelationHeaders.TRACEPARENT, traceparent);
                        })
                .exchange((req, res) -> toBackendResponse(res));
    }

    @Override
    public BackendResponse getDispute(String caseId, String traceparent) {
        String verifiedTenant = TenantContext.require().toString();
        return restClient
                .get()
                .uri("/api/v1/disputes/{caseId}", caseId)
                .headers(
                        headers -> {
                            headers.set(CorrelationHeaders.TENANT_ID, verifiedTenant);
                            addIfPresent(headers, CorrelationHeaders.TRACEPARENT, traceparent);
                        })
                .exchange((req, res) -> toBackendResponse(res));
    }

    @Override
    public BackendResponse listCaseEvents(String caseId, String traceparent) {
        String verifiedTenant = TenantContext.require().toString();
        return restClient
                .get()
                .uri("/api/v1/disputes/{caseId}/events", caseId)
                .headers(
                        headers -> {
                            headers.set(CorrelationHeaders.TENANT_ID, verifiedTenant);
                            addIfPresent(headers, CorrelationHeaders.TRACEPARENT, traceparent);
                        })
                .exchange((req, res) -> toBackendResponse(res));
    }

    @Override
    public BackendResponse fileDispute(
            String requestBody, String idempotencyKey, String traceparent) {
        String verifiedTenant = TenantContext.require().toString();
        return restClient
                .post()
                .uri("/api/v1/disputes")
                .contentType(MediaType.APPLICATION_JSON)
                .headers(
                        headers -> {
                            headers.set(CorrelationHeaders.TENANT_ID, verifiedTenant);
                            addIfPresent(
                                    headers, CorrelationHeaders.IDEMPOTENCY_KEY, idempotencyKey);
                            addIfPresent(headers, CorrelationHeaders.TRACEPARENT, traceparent);
                        })
                .body(requestBody)
                .exchange((req, res) -> toBackendResponse(res));
    }

    @Override
    public BackendResponse transitionState(String caseId, String requestBody, String traceparent) {
        String verifiedTenant = TenantContext.require().toString();
        return restClient
                .patch()
                .uri("/api/v1/disputes/{caseId}/state", caseId)
                .contentType(MediaType.APPLICATION_JSON)
                .headers(
                        headers -> {
                            headers.set(CorrelationHeaders.TENANT_ID, verifiedTenant);
                            addIfPresent(headers, CorrelationHeaders.TRACEPARENT, traceparent);
                        })
                .body(requestBody)
                .exchange((req, res) -> toBackendResponse(res));
    }

    @Override
    public BackendResponse getAnalytics(String traceparent) {
        String verifiedTenant = TenantContext.require().toString();
        return restClient
                .get()
                .uri("/api/v1/disputes/analytics")
                .headers(
                        headers -> {
                            headers.set(CorrelationHeaders.TENANT_ID, verifiedTenant);
                            addIfPresent(headers, CorrelationHeaders.TRACEPARENT, traceparent);
                        })
                .exchange((req, res) -> toBackendResponse(res));
    }

    @Override
    public BackendResponse bulkTransition(String requestBody, String traceparent) {
        String verifiedTenant = TenantContext.require().toString();
        return restClient
                .post()
                .uri("/api/v1/disputes/bulk-transition")
                .contentType(MediaType.APPLICATION_JSON)
                .headers(
                        headers -> {
                            headers.set(CorrelationHeaders.TENANT_ID, verifiedTenant);
                            addIfPresent(headers, CorrelationHeaders.TRACEPARENT, traceparent);
                        })
                .body(requestBody)
                .exchange((req, res) -> toBackendResponse(res));
    }

    @Override
    public BackendResponse deleteTestData(String traceparent) {
        String verifiedTenant = TenantContext.require().toString();
        return restClient
                .delete()
                .uri("/api/v1/disputes/test-data")
                .headers(
                        headers -> {
                            headers.set(CorrelationHeaders.TENANT_ID, verifiedTenant);
                            addIfPresent(headers, CorrelationHeaders.TRACEPARENT, traceparent);
                        })
                .exchange((req, res) -> toBackendResponse(res));
    }

    private static void addIfPresent(
            org.springframework.http.HttpHeaders headers, String name, String value) {
        if (value != null && !value.isBlank()) {
            headers.set(name, value);
        }
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static BackendResponse toBackendResponse(
            RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse res)
            throws java.io.IOException {
        MediaType contentType = res.getHeaders().getContentType();
        String mediaTypeValue =
                contentType != null ? contentType.toString() : MediaType.APPLICATION_JSON_VALUE;
        String body = new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8);
        return new BackendResponse(res.getStatusCode().value(), mediaTypeValue, body);
    }

    public static ResponseEntity<String> toResponseEntity(BackendResponse backend) {
        return ResponseEntity.status(backend.statusCode())
                .contentType(MediaType.parseMediaType(backend.contentType()))
                .body(backend.body());
    }
}
