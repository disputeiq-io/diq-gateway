package io.disputeiq.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.disputeiq.gateway.domain.GatewaySession;
import io.disputeiq.platform.web.CorrelationHeaders;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewaySecurityAndRoutingTest {

    private static final String ALPHA_TENANT = "11111111-1111-1111-1111-111111111111";
    private static final String SPOOFED_TENANT = "99999999-9999-9999-9999-999999999999";

    private static HttpServer backendServer;
    private static final AtomicReference<HttpHeaders> LAST_BACKEND_HEADERS =
            new AtomicReference<>();

    @Autowired private TestRestTemplate restTemplate;

    @BeforeAll
    static void startMockBackend() throws IOException {
        backendServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        backendServer.createContext(
                "/api/v1/disputes",
                exchange -> {
                    HttpHeaders captured = new HttpHeaders();
                    exchange.getRequestHeaders().forEach(captured::addAll);
                    LAST_BACKEND_HEADERS.set(captured);

                    byte[] responseBytes;
                    int status;
                    if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                        status = 201;
                        responseBytes =
                                "{\"id\":\"c0000001-0000-4000-8000-000000000001\",\"state\":\"FILED\"}"
                                        .getBytes(StandardCharsets.UTF_8);
                    } else {
                        status = 200;
                        responseBytes =
                                "{\"items\":[{\"externalReference\":\"NET-ALPHA-1\"}]}"
                                        .getBytes(StandardCharsets.UTF_8);
                    }
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, responseBytes.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(responseBytes);
                    }
                });
        backendServer.start();
    }

    @AfterAll
    static void stopMockBackend() {
        if (backendServer != null) {
            backendServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void registerBackendUrl(DynamicPropertyRegistry registry) {
        registry.add(
                "diq.gateway.dispute-service-url",
                () -> "http://127.0.0.1:" + backendServer.getAddress().getPort());
    }

    @TestConfiguration
    static class StubJwtConfig {

        @Bean
        @Primary
        JwtDecoder stubJwtDecoder() {
            return token ->
                    switch (token) {
                        case "token-alpha" ->
                                buildJwt("analyst.alpha", Map.of("tenant_id", ALPHA_TENANT));
                        case "token-no-tenant" -> buildJwt("missing-tenant-user", Map.of());
                        case "token-bad-tenant" ->
                                buildJwt("bad-tenant-user", Map.of("tenant_id", "not-a-uuid"));
                        default -> throw new IllegalArgumentException("Unknown token");
                    };
        }

        private static Jwt buildJwt(String subject, Map<String, Object> extraClaims) {
            Jwt.Builder builder =
                    Jwt.withTokenValue("stub")
                            .header("alg", "none")
                            .subject(subject)
                            .issuedAt(Instant.now())
                            .expiresAt(Instant.now().plusSeconds(300));
            extraClaims.forEach(builder::claim);
            return builder.build();
        }
    }

    @Test
    void rejectsUnauthenticatedRequestsWith401() {
        ResponseEntity<String> response =
                restTemplate.getForEntity("/api/v1/disputes", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void rejectsJwtMissingOrInvalidTenantClaimWith403ProblemDetail() {
        ResponseEntity<ProblemDetail> missing =
                restTemplate.exchange(
                        "/api/v1/session",
                        HttpMethod.GET,
                        bearerEntity("token-no-tenant", null),
                        ProblemDetail.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(missing.getBody()).isNotNull();
        assertThat(missing.getBody().getTitle()).isEqualTo("Missing Tenant Claim");

        ResponseEntity<ProblemDetail> malformed =
                restTemplate.exchange(
                        "/api/v1/session",
                        HttpMethod.GET,
                        bearerEntity("token-bad-tenant", null),
                        ProblemDetail.class);
        assertThat(malformed.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void resolvesSessionOnVirtualThread() {
        ResponseEntity<GatewaySession> response =
                restTemplate.exchange(
                        "/api/v1/session",
                        HttpMethod.GET,
                        bearerEntity("token-alpha", null),
                        GatewaySession.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().subject()).isEqualTo("analyst.alpha");
        assertThat(response.getBody().tenantId()).isEqualTo(ALPHA_TENANT);
        assertThat(response.getBody().virtualThreadsActive()).isTrue();
    }

    @Test
    void overwritesSpoofedTenantHeaderAndForwardsCorrelationHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth("token-alpha");
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(CorrelationHeaders.TENANT_ID, SPOOFED_TENANT);
        headers.set(CorrelationHeaders.IDEMPOTENCY_KEY, "idem-key-123");
        headers.set(CorrelationHeaders.TRACEPARENT, "00-4bf92f3577b34da6a3ce929d0e0e4736-01");

        ResponseEntity<String> created =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        new HttpEntity<>("{\"externalReference\":\"NET-1\"}", headers),
                        String.class);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        HttpHeaders forwarded = LAST_BACKEND_HEADERS.get();
        assertThat(forwarded.getFirst(CorrelationHeaders.TENANT_ID)).isEqualTo(ALPHA_TENANT);
        assertThat(forwarded.getFirst(CorrelationHeaders.IDEMPOTENCY_KEY))
                .isEqualTo("idem-key-123");
        assertThat(forwarded.getFirst(CorrelationHeaders.TRACEPARENT))
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-01");

        ResponseEntity<String> listed =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.GET,
                        bearerEntity("token-alpha", null),
                        String.class);
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);
    }

    private static HttpEntity<Void> bearerEntity(String token, Void body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return new HttpEntity<>(body, headers);
    }
}
