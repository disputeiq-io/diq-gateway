package io.disputeiq.gateway.infrastructure;

import io.disputeiq.gateway.application.DisputeBackendPort;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.web.CorrelationHeaders;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Virtual-thread blocking {@link RestClient} adapter calling {@code diq-dispute-service}. */
@Component
public class RestClientDisputeBackend implements DisputeBackendPort {

    private final RestClient restClient;

    public RestClientDisputeBackend(GatewayProperties properties, RestClient.Builder builder) {
        this.restClient = builder.baseUrl(properties.disputeServiceUrl()).build();
    }

    @Override
    public BackendResponse listDisputes(String traceparent) {
        String verifiedTenant = TenantContext.require().toString();
        return restClient
                .get()
                .uri("/api/v1/disputes")
                .headers(
                        headers -> {
                            headers.set(CorrelationHeaders.TENANT_ID, verifiedTenant);
                            if (traceparent != null && !traceparent.isBlank()) {
                                headers.set(CorrelationHeaders.TRACEPARENT, traceparent);
                            }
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
                            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                                headers.set(CorrelationHeaders.IDEMPOTENCY_KEY, idempotencyKey);
                            }
                            if (traceparent != null && !traceparent.isBlank()) {
                                headers.set(CorrelationHeaders.TRACEPARENT, traceparent);
                            }
                        })
                .body(requestBody)
                .exchange((req, res) -> toBackendResponse(res));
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
