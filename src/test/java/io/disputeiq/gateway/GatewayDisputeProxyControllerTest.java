package io.disputeiq.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.disputeiq.gateway.api.GatewayDisputeProxyController;
import io.disputeiq.gateway.application.DisputeBackendPort;
import io.disputeiq.gateway.infrastructure.GatewayProperties;
import io.disputeiq.gateway.infrastructure.RestClientDisputeBackend;
import io.disputeiq.platform.idempotency.IdempotencyKey;
import io.disputeiq.platform.idempotency.IdempotencyRecord;
import io.disputeiq.platform.idempotency.IdempotencyStore;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.client.RestClient;

class GatewayDisputeProxyControllerTest {

    @Test
    void returnsBadRequestProblemDetailWhenQueryStringMalformed() throws Exception {
        GatewayProperties props =
                new GatewayProperties(
                        "http://localhost:8082",
                        "http://localhost:8083",
                        "http://localhost:8084",
                        "http://localhost:8085",
                        "http://localhost:8086",
                        "http://localhost:8087",
                        2400);
        assertThat(props.tenantServiceUrl()).isEqualTo("http://localhost:8081");
        DisputeBackendPort backend = new RestClientDisputeBackend(props, RestClient.builder());
        IdempotencyStore noopStore =
                new IdempotencyStore() {
                    @Override
                    public ClaimResult tryClaim(
                            TenantId tenantId,
                            IdempotencyKey key,
                            String fingerprint,
                            Duration lease) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public void complete(
                            TenantId tenantId,
                            IdempotencyKey key,
                            IdempotencyRecord record,
                            Duration ttl) {}

                    @Override
                    public void release(TenantId tenantId, IdempotencyKey key) {}
                };
        GatewayDisputeProxyController controller =
                new GatewayDisputeProxyController(
                        backend, noopStore, Clock.systemUTC(), new ObjectMapper());

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/disputes");
        req.setQueryString("q=100%");

        ResponseEntity<?> response =
                TenantContext.callWith(TenantId.random(), () -> controller.listDisputes(req, null));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isInstanceOf(ProblemDetail.class);
        ProblemDetail problem = (ProblemDetail) response.getBody();
        assertThat(problem.getTitle()).isEqualTo("Invalid Query String");
    }

    @Test
    void transitionStateFailsClosedOnNonTextualOrInvalidJsonAndEnforcesSupervisorRoles() {
        AtomicInteger backendCalls = new AtomicInteger();
        DisputeBackendPort stubBackend =
                new DisputeBackendPort() {
                    @Override
                    public BackendResponse listDisputes(String rawQuery, String traceparent) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public BackendResponse getDispute(String caseId, String traceparent) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public BackendResponse listCaseEvents(String caseId, String traceparent) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public BackendResponse fileDispute(
                            String requestBody, String idempotencyKey, String traceparent) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public BackendResponse transitionState(
                            String caseId, String requestBody, String traceparent) {
                        backendCalls.incrementAndGet();
                        return new BackendResponse(200, "application/json", "{\"ok\":true}");
                    }

                    @Override
                    public BackendResponse getAnalytics(String traceparent) {
                        backendCalls.incrementAndGet();
                        return new BackendResponse(200, "application/json", "{\"totalCases\":5}");
                    }

                    @Override
                    public BackendResponse bulkTransition(String requestBody, String traceparent) {
                        backendCalls.incrementAndGet();
                        return new BackendResponse(
                                200, "application/json", "{\"succeeded\":[],\"failed\":[]}");
                    }

                    @Override
                    public BackendResponse deleteTestData(String traceparent) {
                        backendCalls.incrementAndGet();
                        return new BackendResponse(
                                200,
                                "application/json",
                                "{\"deletedCases\":2,\"deletedEvents\":3}");
                    }
                };
        IdempotencyStore noopStore =
                new IdempotencyStore() {
                    @Override
                    public ClaimResult tryClaim(
                            TenantId tenantId,
                            IdempotencyKey key,
                            String fingerprint,
                            Duration lease) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public void complete(
                            TenantId tenantId,
                            IdempotencyKey key,
                            IdempotencyRecord record,
                            Duration ttl) {}

                    @Override
                    public void release(TenantId tenantId, IdempotencyKey key) {}
                };
        GatewayDisputeProxyController controller =
                new GatewayDisputeProxyController(
                        stubBackend, noopStore, Clock.systemUTC(), new ObjectMapper());

        Jwt analystJwt =
                Jwt.withTokenValue("tok")
                        .header("alg", "none")
                        .subject("analyst")
                        .claim("realm_access", Map.of("roles", List.of("DISPUTE_ANALYST")))
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(60))
                        .build();
        Jwt leadJwt =
                Jwt.withTokenValue("tok-lead")
                        .header("alg", "none")
                        .subject("lead")
                        .claim("realm_access", Map.of("roles", List.of("TEAM_LEAD")))
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(60))
                        .build();

        for (String invalidPayload :
                List.of(
                        "{\"targetState\": 6}",
                        "{\"targetState\": null}",
                        "{bad-json",
                        "{}",
                        "{\"targetState\": \"   \"}")) {
            ResponseEntity<?> invalid =
                    controller.transitionState("case-1", invalidPayload, leadJwt, null);
            assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(invalid.getBody()).isInstanceOf(ProblemDetail.class);
            ProblemDetail problem = (ProblemDetail) invalid.getBody();
            assertThat(problem.getTitle()).isEqualTo("Invalid State Transition Request");
            assertThat(problem.getDetail()).isEqualTo("targetState must be a non-blank string");
            assertThat(problem.getType().toString())
                    .isEqualTo("https://disputeiq.io/errors/invalid-state-transition");
        }
        assertThat(backendCalls.get()).isZero();

        ResponseEntity<?> expiredDenied =
                controller.transitionState(
                        "case-1", "{\"targetState\":\" expired \"}", analystJwt, null);
        assertThat(expiredDenied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ProblemDetail deniedProblem = (ProblemDetail) expiredDenied.getBody();
        assertThat(deniedProblem).isNotNull();
        assertThat(deniedProblem.getDetail())
                .isEqualTo(
                        "Transitioning a dispute to EXPIRED requires TEAM_LEAD, TENANT_ADMIN, or PLATFORM_OPERATOR role");
        assertThat(backendCalls.get()).isZero();

        ResponseEntity<?> nonTerminalAllowed =
                controller.transitionState(
                        "case-1", "{\"targetState\":\"ACCEPTED_LIABILITY\"}", analystJwt, null);
        assertThat(nonTerminalAllowed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(backendCalls.get()).isEqualTo(1);

        ResponseEntity<?> terminalLeadAllowed =
                controller.transitionState("case-1", "{\"targetState\":\"WON\"}", leadJwt, null);
        assertThat(terminalLeadAllowed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(backendCalls.get()).isEqualTo(2);

        Jwt operatorJwt =
                Jwt.withTokenValue("tok-operator")
                        .header("alg", "none")
                        .subject("operator")
                        .claim("realm_access", Map.of("roles", List.of("PLATFORM_OPERATOR")))
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(60))
                        .build();

        ResponseEntity<?> bulkInvalid =
                controller.bulkTransition("{\"targetState\": null}", leadJwt, null);
        assertThat(bulkInvalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(backendCalls.get()).isEqualTo(2);

        ResponseEntity<?> bulkDenied =
                controller.bulkTransition(
                        "{\"caseIds\":[\"c1\"],\"targetState\":\"LOST\"}", analystJwt, null);
        assertThat(bulkDenied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(backendCalls.get()).isEqualTo(2);

        ResponseEntity<?> bulkAllowed =
                controller.bulkTransition(
                        "{\"caseIds\":[\"c1\"],\"targetState\":\"WON\"}", leadJwt, null);
        assertThat(bulkAllowed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(backendCalls.get()).isEqualTo(3);

        ResponseEntity<?> deleteDenied = controller.deleteTestData(leadJwt, null);
        assertThat(deleteDenied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(backendCalls.get()).isEqualTo(3);

        ResponseEntity<?> deleteAllowed = controller.deleteTestData(operatorJwt, null);
        assertThat(deleteAllowed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(backendCalls.get()).isEqualTo(4);

        ResponseEntity<String> analytics = controller.getAnalytics(null);
        assertThat(analytics.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(backendCalls.get()).isEqualTo(5);
    }
}
