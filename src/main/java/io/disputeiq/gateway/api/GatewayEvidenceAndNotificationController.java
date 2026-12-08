package io.disputeiq.gateway.api;

import io.disputeiq.gateway.application.DownstreamProxyPort;
import io.disputeiq.gateway.infrastructure.RestClientDownstreamProxy;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import io.disputeiq.platform.web.CorrelationHeaders;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * Edge proxy routes for document IDP and notification timelines/DLQ/SSE streams, binding verified
 * JWT {@code X-Tenant-Id} onto every downstream request.
 */
@RestController
@RequestMapping("/api/v1")
public class GatewayEvidenceAndNotificationController {

    private final DownstreamProxyPort downstreamProxy;

    public GatewayEvidenceAndNotificationController(DownstreamProxyPort downstreamProxy) {
        this.downstreamProxy = downstreamProxy;
    }

    @GetMapping(
            path = {"/documents", "/documents/**"},
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> getDocuments(
            HttpServletRequest request,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDownstreamProxy.toResponseEntity(
                downstreamProxy.forwardDocument(
                        "GET", pathAndQuery(request), null, null, traceparent));
    }

    @PostMapping(
            path = {"/documents/**"},
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> postDocuments(
            HttpServletRequest request,
            @RequestBody String body,
            @RequestHeader(value = CorrelationHeaders.IDEMPOTENCY_KEY, required = false)
                    String idempotencyKey,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDownstreamProxy.toResponseEntity(
                downstreamProxy.forwardDocument(
                        "POST", pathAndQuery(request), body, idempotencyKey, traceparent));
    }

    @GetMapping(path = "/notifications/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> streamNotifications(
            HttpServletRequest request,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        TenantId verifiedTenant = TenantContext.require();
        String target = pathAndQuery(request);
        StreamingResponseBody body =
                outputStream ->
                        TenantContext.runWith(
                                verifiedTenant,
                                () -> {
                                    try {
                                        downstreamProxy.streamNotifications(
                                                target, traceparent, outputStream);
                                    } catch (java.io.IOException ex) {
                                        throw new java.io.UncheckedIOException(ex);
                                    }
                                });
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).body(body);
    }

    @GetMapping(
            path = {"/notifications/timeline", "/notifications/dlq"},
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> getNotifications(
            HttpServletRequest request,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDownstreamProxy.toResponseEntity(
                downstreamProxy.forwardNotification(
                        "GET", pathAndQuery(request), null, traceparent));
    }

    @PostMapping(
            path = {"/notifications/**"},
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> postNotifications(
            HttpServletRequest request,
            @RequestBody(required = false) String body,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDownstreamProxy.toResponseEntity(
                downstreamProxy.forwardNotification(
                        "POST", pathAndQuery(request), body, traceparent));
    }

    @GetMapping(
            path = {"/knowledge", "/knowledge/**"},
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> getKnowledge(
            HttpServletRequest request,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDownstreamProxy.toResponseEntity(
                downstreamProxy.forwardKnowledge("GET", pathAndQuery(request), null, traceparent));
    }

    @PostMapping(
            path = {"/knowledge/**"},
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> postKnowledge(
            HttpServletRequest request,
            @RequestBody(required = false) String body,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDownstreamProxy.toResponseEntity(
                downstreamProxy.forwardKnowledge("POST", pathAndQuery(request), body, traceparent));
    }

    @GetMapping(
            path = {"/agent", "/agent/**"},
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> getAgent(
            HttpServletRequest request,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDownstreamProxy.toResponseEntity(
                downstreamProxy.forwardAgent("GET", pathAndQuery(request), null, traceparent));
    }

    @PostMapping(path = "/agent/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> streamAgentChat(
            HttpServletRequest request,
            @RequestBody String body,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        TenantId verifiedTenant = TenantContext.require();
        String target = pathAndQuery(request);
        StreamingResponseBody streamBody =
                outputStream ->
                        TenantContext.runWith(
                                verifiedTenant,
                                () -> {
                                    try {
                                        downstreamProxy.streamAgentChat(
                                                target, body, traceparent, outputStream);
                                    } catch (java.io.IOException ex) {
                                        throw new java.io.UncheckedIOException(ex);
                                    }
                                });
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).body(streamBody);
    }

    @PostMapping(
            path = {"/agent/**"},
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> postAgent(
            HttpServletRequest request,
            @RequestBody(required = false) String body,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDownstreamProxy.toResponseEntity(
                downstreamProxy.forwardAgent("POST", pathAndQuery(request), body, traceparent));
    }

    @PostMapping(
            path = {"/simulator/**"},
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> postSimulator(
            HttpServletRequest request,
            @RequestBody(required = false) String body,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDownstreamProxy.toResponseEntity(
                downstreamProxy.forwardSimulator("POST", pathAndQuery(request), body, traceparent));
    }

    @GetMapping(
            path = "/tenants/current",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> getCurrentTenant(
            HttpServletRequest request,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDownstreamProxy.toResponseEntity(
                downstreamProxy.forwardTenant("GET", pathAndQuery(request), null, traceparent));
    }

    private static String pathAndQuery(HttpServletRequest request) {
        String query = request.getQueryString();
        return (query == null || query.isBlank())
                ? request.getRequestURI()
                : request.getRequestURI() + "?" + query;
    }
}
