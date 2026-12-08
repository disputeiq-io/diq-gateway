package io.disputeiq.gateway.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.disputeiq.gateway.application.DisputeBackendPort;
import io.disputeiq.gateway.infrastructure.JwtRoleExtractor;
import io.disputeiq.gateway.infrastructure.RestClientDisputeBackend;
import io.disputeiq.platform.idempotency.IdempotencyKey;
import io.disputeiq.platform.idempotency.IdempotencyRecord;
import io.disputeiq.platform.idempotency.IdempotencyStore;
import io.disputeiq.platform.idempotency.RequestFingerprint;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import io.disputeiq.platform.web.CorrelationHeaders;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Edge proxy for dispute endpoints. Overwrites inbound {@code X-Tenant-Id} with the verified JWT
 * claim and enforces gateway-level {@code Idempotency-Key} semantics on mutations.
 */
@RestController
@RequestMapping("/api/v1/disputes")
public class GatewayDisputeProxyController {

    private static final Duration IN_FLIGHT_LEASE = Duration.ofSeconds(30);
    private static final Duration COMPLETED_TTL = Duration.ofHours(24);
    private static final Set<String> TERMINAL_SETTLEMENT_STATES = Set.of("WON", "LOST", "EXPIRED");
    private static final Set<String> SUPERVISOR_ROLES =
            Set.of("TEAM_LEAD", "TENANT_ADMIN", "PLATFORM_OPERATOR");
    private static final Set<String> PLATFORM_OPERATOR_ROLES = Set.of("PLATFORM_OPERATOR");

    private final DisputeBackendPort disputeBackend;
    private final IdempotencyStore idempotencyStore;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public GatewayDisputeProxyController(
            DisputeBackendPort disputeBackend,
            IdempotencyStore idempotencyStore,
            Clock clock,
            ObjectMapper objectMapper) {
        this.disputeBackend = disputeBackend;
        this.idempotencyStore = idempotencyStore;
        this.clock = clock;
        this.objectMapper = objectMapper;
    }

    @GetMapping(
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<?> listDisputes(
            HttpServletRequest request,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        try {
            return RestClientDisputeBackend.toResponseEntity(
                    disputeBackend.listDisputes(request.getQueryString(), traceparent));
        } catch (IllegalArgumentException ex) {
            return problemResponse(
                    HttpStatus.BAD_REQUEST,
                    "https://disputeiq.io/errors/invalid-query",
                    "Invalid Query String",
                    "Malformed query parameter encoding");
        }
    }

    @GetMapping(
            path = "/analytics",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> getAnalytics(
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDisputeBackend.toResponseEntity(disputeBackend.getAnalytics(traceparent));
    }

    @GetMapping(
            path = "/{caseId}",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> getDispute(
            @PathVariable String caseId,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDisputeBackend.toResponseEntity(
                disputeBackend.getDispute(caseId, traceparent));
    }

    @GetMapping(
            path = "/{caseId}/events",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<String> listCaseEvents(
            @PathVariable String caseId,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        return RestClientDisputeBackend.toResponseEntity(
                disputeBackend.listCaseEvents(caseId, traceparent));
    }

    @PostMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<?> fileDispute(
            @RequestBody String requestBody,
            @RequestHeader(value = CorrelationHeaders.IDEMPOTENCY_KEY, required = false)
                    String rawIdempotencyKey,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        if (rawIdempotencyKey == null || rawIdempotencyKey.isBlank()) {
            return RestClientDisputeBackend.toResponseEntity(
                    disputeBackend.fileDispute(requestBody, null, traceparent));
        }

        IdempotencyKey key;
        try {
            key = IdempotencyKey.of(rawIdempotencyKey);
        } catch (IllegalArgumentException ex) {
            return problemResponse(
                    HttpStatus.BAD_REQUEST,
                    "https://disputeiq.io/errors/invalid-idempotency-key",
                    "Invalid Idempotency-Key",
                    ex.getMessage());
        }

        TenantId tenantId = TenantContext.require();
        String fingerprint = RequestFingerprint.sha256Hex("POST", "/api/v1/disputes", requestBody);
        IdempotencyStore.ClaimResult claim =
                idempotencyStore.tryClaim(tenantId, key, fingerprint, IN_FLIGHT_LEASE);

        return switch (claim) {
            case IdempotencyStore.Replay replay ->
                    ResponseEntity.status(replay.record().statusCode())
                            .contentType(MediaType.parseMediaType(replay.record().contentType()))
                            .header(CorrelationHeaders.IDEMPOTENT_REPLAYED, "true")
                            .body(replay.record().responseBody());
            case IdempotencyStore.InFlight ignored -> conflictRetryAfter();
            case IdempotencyStore.PayloadMismatch ignored ->
                    problemResponse(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "https://disputeiq.io/errors/idempotency-mismatch",
                            "Idempotency Key Payload Mismatch",
                            "Idempotency-Key cannot be reused with a different request payload");
            case IdempotencyStore.Claimed ignored ->
                    executeAndRecord(tenantId, key, fingerprint, requestBody, traceparent);
        };
    }

    @PatchMapping(
            path = "/{caseId}/state",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<?> transitionState(
            @PathVariable String caseId,
            @RequestBody String requestBody,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        ResponseEntity<ProblemDetail> rejection = validateStateTransition(requestBody, jwt);
        if (rejection != null) {
            return rejection;
        }
        return RestClientDisputeBackend.toResponseEntity(
                disputeBackend.transitionState(caseId, requestBody, traceparent));
    }

    @PostMapping(
            path = "/bulk-transition",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<?> bulkTransition(
            @RequestBody String requestBody,
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        ResponseEntity<ProblemDetail> rejection = validateStateTransition(requestBody, jwt);
        if (rejection != null) {
            return rejection;
        }
        return RestClientDisputeBackend.toResponseEntity(
                disputeBackend.bulkTransition(requestBody, traceparent));
    }

    @DeleteMapping(
            path = "/test-data",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
    public ResponseEntity<?> deleteTestData(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = CorrelationHeaders.TRACEPARENT, required = false)
                    String traceparent) {
        if (!JwtRoleExtractor.hasAnyRole(jwt, PLATFORM_OPERATOR_ROLES)) {
            return problemResponse(
                    HttpStatus.FORBIDDEN,
                    "https://disputeiq.io/errors/insufficient-role",
                    "Insufficient Role Permissions",
                    "Deleting test data requires PLATFORM_OPERATOR role");
        }
        return RestClientDisputeBackend.toResponseEntity(
                disputeBackend.deleteTestData(traceparent));
    }

    private ResponseEntity<ProblemDetail> validateStateTransition(String requestBody, Jwt jwt) {
        String normalizedState = parseNormalizedTargetState(requestBody);
        if (normalizedState == null) {
            return problemResponse(
                    HttpStatus.BAD_REQUEST,
                    "https://disputeiq.io/errors/invalid-state-transition",
                    "Invalid State Transition Request",
                    "targetState must be a non-blank string");
        }
        if (TERMINAL_SETTLEMENT_STATES.contains(normalizedState)
                && !JwtRoleExtractor.hasAnyRole(jwt, SUPERVISOR_ROLES)) {
            return problemResponse(
                    HttpStatus.FORBIDDEN,
                    "https://disputeiq.io/errors/insufficient-role",
                    "Insufficient Role Permissions",
                    "Transitioning a dispute to "
                            + normalizedState
                            + " requires TEAM_LEAD, TENANT_ADMIN, or PLATFORM_OPERATOR role");
        }
        return null;
    }

    private String parseNormalizedTargetState(String requestBody) {
        try {
            JsonNode root = objectMapper.readTree(requestBody);
            if (root == null) {
                return null;
            }
            JsonNode targetNode = root.path("targetState");
            if (!targetNode.isTextual()) {
                return null;
            }
            String trimmed = targetNode.asText().trim();
            return trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private ResponseEntity<String> executeAndRecord(
            TenantId tenantId,
            IdempotencyKey key,
            String fingerprint,
            String requestBody,
            String traceparent) {
        try {
            DisputeBackendPort.BackendResponse backend =
                    disputeBackend.fileDispute(requestBody, key.value(), traceparent);
            if (backend.statusCode() >= 500) {
                idempotencyStore.release(tenantId, key);
                return RestClientDisputeBackend.toResponseEntity(backend);
            }
            idempotencyStore.complete(
                    tenantId,
                    key,
                    new IdempotencyRecord(
                            backend.statusCode(),
                            backend.contentType(),
                            backend.body(),
                            fingerprint,
                            clock.instant()),
                    COMPLETED_TTL);
            return ResponseEntity.status(backend.statusCode())
                    .contentType(MediaType.parseMediaType(backend.contentType()))
                    .header(CorrelationHeaders.IDEMPOTENT_REPLAYED, "false")
                    .body(backend.body());
        } catch (RuntimeException ex) {
            idempotencyStore.release(tenantId, key);
            throw ex;
        }
    }

    private static ResponseEntity<ProblemDetail> conflictRetryAfter() {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.CONFLICT,
                        "Another request with this Idempotency-Key is currently in progress");
        problem.setType(URI.create("https://disputeiq.io/errors/idempotency-in-flight"));
        problem.setTitle("Request In Progress");
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    private static ResponseEntity<ProblemDetail> problemResponse(
            HttpStatus status, String typeUri, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(typeUri));
        problem.setTitle(title);
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }
}
