package io.disputeiq.gateway.api;

import io.disputeiq.gateway.application.DisputeBackendPort;
import io.disputeiq.gateway.infrastructure.RestClientDisputeBackend;
import io.disputeiq.platform.web.CorrelationHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Edge proxy for dispute endpoints. Inbound {@code X-Tenant-Id} headers are never trusted; {@link
 * RestClientDisputeBackend} always overwrites the header from the verified JWT claim.
 */
@RestController
@RequestMapping("/api/v1/disputes")
public class GatewayDisputeProxyController {

    private final DisputeBackendPort disputeBackend;

    public GatewayDisputeProxyController(DisputeBackendPort disputeBackend) {
        this.disputeBackend = disputeBackend;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> listDisputes(
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDisputeBackend.toResponseEntity(disputeBackend.listDisputes(traceparent));
    }

    @PostMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> fileDispute(
            @RequestBody String requestBody,
            @RequestHeader(value = CorrelationHeaders.IDEMPOTENCY_KEY, required = false)
                    String idempotencyKey,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDisputeBackend.toResponseEntity(
                disputeBackend.fileDispute(requestBody, idempotencyKey, traceparent));
    }
}
