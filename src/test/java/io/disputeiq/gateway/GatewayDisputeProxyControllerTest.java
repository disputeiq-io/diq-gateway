package io.disputeiq.gateway;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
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
                new GatewayDisputeProxyController(backend, noopStore, Clock.systemUTC());

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/disputes");
        req.setQueryString("q=100%");

        ResponseEntity<?> response =
                TenantContext.callWith(TenantId.random(), () -> controller.listDisputes(req, null));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isInstanceOf(ProblemDetail.class);
        ProblemDetail problem = (ProblemDetail) response.getBody();
        assertThat(problem.getTitle()).isEqualTo("Invalid Query String");
    }
}
