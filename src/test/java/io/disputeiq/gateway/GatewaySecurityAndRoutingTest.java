package io.disputeiq.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.disputeiq.gateway.domain.GatewaySession;
import io.disputeiq.platform.web.CorrelationHeaders;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
    private static final String BETA_TENANT = "22222222-2222-2222-2222-222222222222";
    private static final String QA_E2E_TENANT = "33333333-3333-3333-3333-333333333333";
    private static final String SPOOFED_TENANT = "99999999-9999-9999-9999-999999999999";

    private static HttpServer backendServer;
    private static final AtomicReference<HttpHeaders> LAST_BACKEND_HEADERS =
            new AtomicReference<>();
    private static final AtomicReference<String> LAST_DISPUTE_QUERY = new AtomicReference<>();
    private static final AtomicInteger BACKEND_POST_COUNT = new AtomicInteger();
    private static final AtomicBoolean FAIL_NEXT_POST = new AtomicBoolean(false);

    @Autowired private TestRestTemplate restTemplate;

    @BeforeAll
    static void startMockBackend() throws IOException {
        backendServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        backendServer.createContext(
                "/api/v1/disputes", GatewaySecurityAndRoutingTest::handleDisputeRequest);
        backendServer.createContext(
                "/api/v1/documents",
                exchange -> {
                    HttpHeaders captured = new HttpHeaders();
                    exchange.getRequestHeaders().forEach(captured::addAll);
                    LAST_BACKEND_HEADERS.set(captured);

                    byte[] responseBytes =
                            "{\"items\":[],\"maskedPanCount\":1}".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                        exchange.getResponseHeaders()
                                .add(CorrelationHeaders.IDEMPOTENT_REPLAYED, "false");
                        exchange.sendResponseHeaders(201, responseBytes.length);
                    } else {
                        exchange.sendResponseHeaders(200, responseBytes.length);
                    }
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(responseBytes);
                    }
                });
        backendServer.createContext(
                "/api/v1/notifications",
                exchange -> {
                    HttpHeaders captured = new HttpHeaders();
                    exchange.getRequestHeaders().forEach(captured::addAll);
                    LAST_BACKEND_HEADERS.set(captured);

                    if (exchange.getRequestURI().getPath().endsWith("/stream")) {
                        byte[] sseBytes =
                                "event:connected\ndata:{\"tenantId\":\"alpha\"}\n\n"
                                        .getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                        exchange.sendResponseHeaders(200, sseBytes.length);
                        try (OutputStream os = exchange.getResponseBody()) {
                            os.write(sseBytes);
                        }
                        return;
                    }
                    byte[] responseBytes =
                            "{\"items\":[],\"status\":\"PROCESSED\"}"
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, responseBytes.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(responseBytes);
                    }
                });
        backendServer.createContext(
                "/api/v1/knowledge",
                exchange -> {
                    HttpHeaders captured = new HttpHeaders();
                    exchange.getRequestHeaders().forEach(captured::addAll);
                    LAST_BACKEND_HEADERS.set(captured);

                    byte[] responseBytes =
                            "{\"items\":[{\"ruleCode\":\"RULE-VISA-10.4-CE30\"}]}"
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(
                            "POST".equalsIgnoreCase(exchange.getRequestMethod())
                                            && exchange.getRequestURI()
                                                    .getPath()
                                                    .endsWith("/sources")
                                    ? 201
                                    : 200,
                            responseBytes.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(responseBytes);
                    }
                });
        backendServer.createContext(
                "/api/v1/agent",
                exchange -> {
                    HttpHeaders captured = new HttpHeaders();
                    exchange.getRequestHeaders().forEach(captured::addAll);
                    LAST_BACKEND_HEADERS.set(captured);

                    if (exchange.getRequestURI().getPath().endsWith("/chat/stream")) {
                        byte[] sseBytes =
                                "event:citations\ndata:[]\n\nevent:token\ndata:{\"text\":\"Grounded.\"}\n\nevent:done\ndata:{\"groundednessScore\":1.0}\n\n"
                                        .getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                        exchange.sendResponseHeaders(200, sseBytes.length);
                        try (OutputStream os = exchange.getResponseBody()) {
                            os.write(sseBytes);
                        }
                        return;
                    }

                    byte[] responseBytes =
                            "{\"decision\":\"RECOMMEND_REPRESENTMENT\",\"groundednessScore\":1.0}"
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(
                            "POST".equalsIgnoreCase(exchange.getRequestMethod())
                                            && (exchange.getRequestURI()
                                                            .getPath()
                                                            .endsWith("/triage")
                                                    || exchange.getRequestURI()
                                                            .getPath()
                                                            .endsWith("/review"))
                                    ? 201
                                    : 200,
                            responseBytes.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(responseBytes);
                    }
                });
        backendServer.createContext(
                "/api/v1/simulator",
                exchange -> {
                    HttpHeaders captured = new HttpHeaders();
                    exchange.getRequestHeaders().forEach(captured::addAll);
                    LAST_BACKEND_HEADERS.set(captured);

                    byte[] responseBytes =
                            "{\"uniqueDisputes\":5,\"totalAttempts\":20,\"createdOrReplayedSuccesses\":20,\"distinctCaseIdsObserved\":5,\"durationMs\":42,\"executedOnVirtualThreads\":true}"
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, responseBytes.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(responseBytes);
                    }
                });
        backendServer.createContext(
                "/api/v1/tenants",
                exchange -> {
                    HttpHeaders captured = new HttpHeaders();
                    exchange.getRequestHeaders().forEach(captured::addAll);
                    LAST_BACKEND_HEADERS.set(captured);

                    byte[] responseBytes =
                            ("{\"id\":\""
                                            + QA_E2E_TENANT
                                            + "\",\"slug\":\"qa-e2e\",\"requestsPerMinute\":2400,\"monthlyTokenBudget\":2000000}")
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, responseBytes.length);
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
        registry.add(
                "diq.gateway.document-service-url",
                () -> "http://127.0.0.1:" + backendServer.getAddress().getPort());
        registry.add(
                "diq.gateway.knowledge-service-url",
                () -> "http://127.0.0.1:" + backendServer.getAddress().getPort());
        registry.add(
                "diq.gateway.agent-service-url",
                () -> "http://127.0.0.1:" + backendServer.getAddress().getPort());
        registry.add(
                "diq.gateway.notification-service-url",
                () -> "http://127.0.0.1:" + backendServer.getAddress().getPort());
        registry.add(
                "diq.gateway.simulator-service-url",
                () -> "http://127.0.0.1:" + backendServer.getAddress().getPort());
        registry.add(
                "diq.gateway.tenant-service-url",
                () -> "http://127.0.0.1:" + backendServer.getAddress().getPort());
        registry.add("diq.gateway.rate-limit-per-minute", () -> "50");
    }

    @TestConfiguration
    static class StubJwtConfig {

        @Bean
        @Primary
        JwtDecoder stubJwtDecoder() {
            return token ->
                    switch (token) {
                        case "token-alpha" ->
                                buildJwt(
                                        "analyst.alpha",
                                        Map.of(
                                                "tenant_id",
                                                ALPHA_TENANT,
                                                "realm_access",
                                                Map.of(
                                                        "roles",
                                                        List.of("TEAM_LEAD", "DISPUTE_ANALYST"))));
                        case "token-alpha-analyst" ->
                                buildJwt(
                                        "analyst.junior",
                                        Map.of(
                                                "tenant_id",
                                                ALPHA_TENANT,
                                                "realm_access",
                                                Map.of("roles", List.of("DISPUTE_ANALYST"))));
                        case "token-beta" ->
                                buildJwt(
                                        "analyst.beta",
                                        Map.of(
                                                "tenant_id",
                                                BETA_TENANT,
                                                "realm_access",
                                                Map.of(
                                                        "roles",
                                                        List.of("TEAM_LEAD", "DISPUTE_ANALYST"))));
                        case "token-e2e" ->
                                buildJwt(
                                        "qa.e2e@sandbox-e2e.example",
                                        Map.of(
                                                "tenant_id",
                                                QA_E2E_TENANT,
                                                "realm_access",
                                                Map.of(
                                                        "roles",
                                                        List.of(
                                                                "PLATFORM_OPERATOR",
                                                                "TEAM_LEAD",
                                                                "DISPUTE_ANALYST"))));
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
                        bearerEntity("token-no-tenant"),
                        ProblemDetail.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(missing.getBody()).isNotNull();
        assertThat(missing.getBody().getTitle()).isEqualTo("Missing Tenant Claim");

        ResponseEntity<ProblemDetail> malformed =
                restTemplate.exchange(
                        "/api/v1/session",
                        HttpMethod.GET,
                        bearerEntity("token-bad-tenant"),
                        ProblemDetail.class);
        assertThat(malformed.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void resolvesSessionOnVirtualThread() {
        ResponseEntity<GatewaySession> response =
                restTemplate.exchange(
                        "/api/v1/session",
                        HttpMethod.GET,
                        bearerEntity("token-alpha"),
                        GatewaySession.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().subject()).isEqualTo("analyst.alpha");
        assertThat(response.getBody().tenantId()).isEqualTo(ALPHA_TENANT);
        assertThat(response.getBody().virtualThreadsActive()).isTrue();
        assertThat(response.getBody().roles()).containsExactly("TEAM_LEAD", "DISPUTE_ANALYST");
    }

    @Test
    void enforcesSupervisorRolesForTerminalSettlementTransitions() {
        HttpHeaders analystHeaders = new HttpHeaders();
        analystHeaders.setBearerAuth("token-alpha-analyst");
        analystHeaders.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<ProblemDetail> wonDenied =
                restTemplate.exchange(
                        "/api/v1/disputes/c0000001-0000-4000-8000-000000000001/state",
                        HttpMethod.PATCH,
                        new HttpEntity<>("{\"targetState\":\"WON\"}", analystHeaders),
                        ProblemDetail.class);
        assertThat(wonDenied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(wonDenied.getBody()).isNotNull();
        assertThat(wonDenied.getBody().getTitle()).isEqualTo("Insufficient Role Permissions");
        assertThat(wonDenied.getBody().getDetail())
                .isEqualTo(
                        "Transitioning a dispute to WON requires TEAM_LEAD, TENANT_ADMIN, or PLATFORM_OPERATOR role");

        LAST_BACKEND_HEADERS.set(null);
        for (String invalidPayload :
                List.of("{\"targetState\": 6}", "{\"targetState\": null}", "{bad-json", "{}")) {
            ResponseEntity<ProblemDetail> badTransition =
                    restTemplate.exchange(
                            "/api/v1/disputes/c0000001-0000-4000-8000-000000000001/state",
                            HttpMethod.PATCH,
                            new HttpEntity<>(invalidPayload, analystHeaders),
                            ProblemDetail.class);
            assertThat(badTransition.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(badTransition.getBody()).isNotNull();
            assertThat(badTransition.getBody().getTitle())
                    .isEqualTo("Invalid State Transition Request");
        }
        assertThat(LAST_BACKEND_HEADERS.get()).isNull();

        ResponseEntity<ProblemDetail> lostDenied =
                restTemplate.exchange(
                        "/api/v1/disputes/c0000001-0000-4000-8000-000000000001/state",
                        HttpMethod.PATCH,
                        new HttpEntity<>("{\"targetState\":\"LOST\"}", analystHeaders),
                        ProblemDetail.class);
        assertThat(lostDenied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(lostDenied.getBody()).isNotNull();
        assertThat(lostDenied.getBody().getTitle()).isEqualTo("Insufficient Role Permissions");

        ResponseEntity<String> nonTerminalAllowed =
                restTemplate.exchange(
                        "/api/v1/disputes/c0000001-0000-4000-8000-000000000001/state",
                        HttpMethod.PATCH,
                        new HttpEntity<>(
                                "{\"targetState\":\"EVIDENCE_COLLECTION\"}", analystHeaders),
                        String.class);
        assertThat(nonTerminalAllowed.getStatusCode()).isEqualTo(HttpStatus.OK);

        HttpHeaders leadHeaders = new HttpHeaders();
        leadHeaders.setBearerAuth("token-alpha");
        leadHeaders.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> leadWonAllowed =
                restTemplate.exchange(
                        "/api/v1/disputes/c0000001-0000-4000-8000-000000000001/state",
                        HttpMethod.PATCH,
                        new HttpEntity<>("{\"targetState\":\"WON\"}", leadHeaders),
                        String.class);
        assertThat(leadWonAllowed.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void overwritesSpoofedTenantHeaderReplaysIdempotentRequestsAndPropagatesState() {
        int beforeCount = BACKEND_POST_COUNT.get();

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth("token-alpha");
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(CorrelationHeaders.TENANT_ID, SPOOFED_TENANT);
        headers.set(CorrelationHeaders.IDEMPOTENCY_KEY, "idem-gw-001");
        headers.set(CorrelationHeaders.TRACEPARENT, "00-4bf92f3577b34da6a3ce929d0e0e4736-01");

        String body = "{\"externalReference\":\"NET-1\"}";
        ResponseEntity<String> first =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        new HttpEntity<>(body, headers),
                        String.class);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(first.getHeaders().getFirst(CorrelationHeaders.IDEMPOTENT_REPLAYED))
                .isEqualTo("false");
        assertThat(BACKEND_POST_COUNT.get()).isEqualTo(beforeCount + 1);
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);

        // Duplicate request with identical key + body replays from gateway without hitting backend.
        ResponseEntity<String> replay =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        new HttpEntity<>(body, headers),
                        String.class);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replay.getHeaders().getFirst(CorrelationHeaders.IDEMPOTENT_REPLAYED))
                .isEqualTo("true");
        assertThat(BACKEND_POST_COUNT.get()).isEqualTo(beforeCount + 1);

        // Same key with different payload returns 422 Unprocessable Entity.
        ResponseEntity<ProblemDetail> mismatch =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        new HttpEntity<>("{\"externalReference\":\"NET-DIFFERENT\"}", headers),
                        ProblemDetail.class);
        assertThat(mismatch.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // GET by ID and PATCH state forward verified tenant header.
        ResponseEntity<String> fetched =
                restTemplate.exchange(
                        "/api/v1/disputes/c0000001-0000-4000-8000-000000000001",
                        HttpMethod.GET,
                        bearerEntity("token-alpha"),
                        String.class);
        assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);

        HttpHeaders patchHeaders = new HttpHeaders();
        patchHeaders.setBearerAuth("token-alpha");
        patchHeaders.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> patched =
                restTemplate.exchange(
                        "/api/v1/disputes/c0000001-0000-4000-8000-000000000001/state",
                        HttpMethod.PATCH,
                        new HttpEntity<>("{\"targetState\":\"EVIDENCE_COLLECTION\"}", patchHeaders),
                        String.class);
        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> events =
                restTemplate.exchange(
                        "/api/v1/disputes/c0000001-0000-4000-8000-000000000001/events",
                        HttpMethod.GET,
                        bearerEntity("token-alpha"),
                        String.class);
        assertThat(events.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> docExtract =
                restTemplate.exchange(
                        "/api/v1/documents/extract",
                        HttpMethod.POST,
                        new HttpEntity<>("{\"rawText\":\"ok\"}", headers),
                        String.class);
        assertThat(docExtract.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(docExtract.getHeaders().getFirst(CorrelationHeaders.IDEMPOTENT_REPLAYED))
                .isEqualTo("false");
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);

        ResponseEntity<String> docsList =
                restTemplate.exchange(
                        "/api/v1/documents?caseId=c0000001-0000-4000-8000-000000000001",
                        HttpMethod.GET,
                        bearerEntity("token-alpha"),
                        String.class);
        assertThat(docsList.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> timeline =
                restTemplate.exchange(
                        "/api/v1/notifications/timeline?caseId=c0000001-0000-4000-8000-000000000001",
                        HttpMethod.GET,
                        bearerEntity("token-alpha"),
                        String.class);
        assertThat(timeline.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> dlqReplay =
                restTemplate.exchange(
                        "/api/v1/notifications/dlq/dlq-1/replay",
                        HttpMethod.POST,
                        bearerEntity("token-alpha"),
                        String.class);
        assertThat(dlqReplay.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> sse =
                restTemplate.exchange(
                        "/api/v1/notifications/stream",
                        HttpMethod.GET,
                        bearerEntity("token-alpha"),
                        String.class);
        assertThat(sse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sse.getBody()).contains("event:connected");

        ResponseEntity<String> knowledgeSearch =
                restTemplate.exchange(
                        "/api/v1/knowledge/search",
                        HttpMethod.POST,
                        new HttpEntity<>("{\"query\":\"CE 3.0\"}", headers),
                        String.class);
        assertThat(knowledgeSearch.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);

        ResponseEntity<String> knowledgeChunks =
                restTemplate.exchange(
                        "/api/v1/knowledge/chunks",
                        HttpMethod.GET,
                        bearerEntity("token-alpha"),
                        String.class);
        assertThat(knowledgeChunks.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> agentTriage =
                restTemplate.exchange(
                        "/api/v1/agent/triage",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"caseId\":\"c0000001-0000-4000-8000-000000000001\"}", headers),
                        String.class);
        assertThat(agentTriage.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);

        ResponseEntity<String> agentRecs =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations",
                        HttpMethod.GET,
                        bearerEntity("token-alpha"),
                        String.class);
        assertThat(agentRecs.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> copilotStream =
                restTemplate.exchange(
                        "/api/v1/agent/chat/stream",
                        HttpMethod.POST,
                        new HttpEntity<>("{\"question\":\"What is missing?\"}", headers),
                        String.class);
        assertThat(copilotStream.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(copilotStream.getBody()).contains("event:token");
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);

        ResponseEntity<String> simulatorStorm =
                restTemplate.exchange(
                        "/api/v1/simulator/duplicate-storm",
                        HttpMethod.POST,
                        new HttpEntity<>("{\"uniqueDisputes\":5,\"retriesPerDispute\":4}", headers),
                        String.class);
        assertThat(simulatorStorm.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(simulatorStorm.getBody()).contains("\"distinctCaseIdsObserved\":5");
    }

    @Test
    void forwardsDisputeListQueryParametersAndAgentReviewStatus() {
        LAST_DISPUTE_QUERY.set("sentinel-not-cleared");
        ResponseEntity<String> filteredList =
                restTemplate.exchange(
                        URI.create(
                                "/api/v1/disputes?limit=10&state=FILED&q=Acme%20Co&cursor=abc_123"),
                        HttpMethod.GET,
                        bearerEntity("token-alpha"),
                        String.class);
        assertThat(filteredList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(LAST_DISPUTE_QUERY.get())
                .isEqualTo("limit=10&state=FILED&q=Acme%20Co&cursor=abc_123");
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);

        LAST_DISPUTE_QUERY.set("sentinel-not-cleared");
        ResponseEntity<String> unfilteredList =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.GET,
                        bearerEntity("token-alpha"),
                        String.class);
        assertThat(unfilteredList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(LAST_DISPUTE_QUERY.get()).isNull();
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);

        HttpHeaders reviewHeaders = new HttpHeaders();
        reviewHeaders.setBearerAuth("token-alpha");
        reviewHeaders.setContentType(MediaType.APPLICATION_JSON);
        reviewHeaders.set(CorrelationHeaders.TENANT_ID, SPOOFED_TENANT);
        ResponseEntity<String> agentReview =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations/rec-1/review",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"targetState\":\"RESPONDED\",\"finalDraft\":\"Edited representment draft\"}",
                                reviewHeaders),
                        String.class);
        assertThat(agentReview.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);
    }

    @Test
    void releasesIdempotencyKeyOn5xxAndEnforcesPerTenantRateLimit() {
        FAIL_NEXT_POST.set(true);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth("token-beta");
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(CorrelationHeaders.IDEMPOTENCY_KEY, "idem-beta-5xx");
        String body = "{\"externalReference\":\"NET-BETA-503\"}";

        ResponseEntity<String> failed =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        new HttpEntity<>(body, headers),
                        String.class);
        assertThat(failed.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        // Key was released on 503, so retry succeeds cleanly.
        ResponseEntity<String> retried =
                restTemplate.exchange(
                        "/api/v1/disputes",
                        HttpMethod.POST,
                        new HttpEntity<>(body, headers),
                        String.class);
        assertThat(retried.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(retried.getHeaders().getFirst(CorrelationHeaders.IDEMPOTENT_REPLAYED))
                .isEqualTo("false");

        // Exhaust tenant Beta's 50-req/min rate limit and assert 429 Too Many Requests.
        HttpStatus lastStatus = HttpStatus.OK;
        for (int i = 0; i < 55; i++) {
            ResponseEntity<String> res =
                    restTemplate.exchange(
                            "/api/v1/disputes",
                            HttpMethod.GET,
                            bearerEntity("token-beta"),
                            String.class);
            lastStatus = HttpStatus.valueOf(res.getStatusCode().value());
            if (lastStatus == HttpStatus.TOO_MANY_REQUESTS) {
                break;
            }
        }
        assertThat(lastStatus).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    void routesAnalyticsBulkTransitionTestDataCleanupTenantCurrentAndAgentHitlRoutes() {
        HttpHeaders spoofedAlphaHeaders = new HttpHeaders();
        spoofedAlphaHeaders.setBearerAuth("token-alpha");
        spoofedAlphaHeaders.setContentType(MediaType.APPLICATION_JSON);
        spoofedAlphaHeaders.set(CorrelationHeaders.TENANT_ID, SPOOFED_TENANT);

        ResponseEntity<String> analytics =
                restTemplate.exchange(
                        "/api/v1/disputes/analytics",
                        HttpMethod.GET,
                        new HttpEntity<>(spoofedAlphaHeaders),
                        String.class);
        assertThat(analytics.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(analytics.getBody()).contains("\"totalCases\":4");
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);

        HttpHeaders analystHeaders = new HttpHeaders();
        analystHeaders.setBearerAuth("token-alpha-analyst");
        analystHeaders.setContentType(MediaType.APPLICATION_JSON);

        LAST_BACKEND_HEADERS.set(null);
        ResponseEntity<ProblemDetail> bulkBadState =
                restTemplate.exchange(
                        "/api/v1/disputes/bulk-transition",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"caseIds\":[\"c1\"],\"targetState\":42}", analystHeaders),
                        ProblemDetail.class);
        assertThat(bulkBadState.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(LAST_BACKEND_HEADERS.get()).isNull();

        ResponseEntity<ProblemDetail> bulkAnalystWonDenied =
                restTemplate.exchange(
                        "/api/v1/disputes/bulk-transition",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"caseIds\":[\"c0000001-0000-4000-8000-000000000001\"],\"targetState\":\"WON\"}",
                                analystHeaders),
                        ProblemDetail.class);
        assertThat(bulkAnalystWonDenied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(LAST_BACKEND_HEADERS.get()).isNull();

        ResponseEntity<String> bulkLeadWonAllowed =
                restTemplate.exchange(
                        "/api/v1/disputes/bulk-transition",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"caseIds\":[\"c0000001-0000-4000-8000-000000000001\"],\"targetState\":\"WON\"}",
                                spoofedAlphaHeaders),
                        String.class);
        assertThat(bulkLeadWonAllowed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);

        LAST_BACKEND_HEADERS.set(null);
        ResponseEntity<ProblemDetail> cleanupDeniedForLead =
                restTemplate.exchange(
                        "/api/v1/disputes/test-data",
                        HttpMethod.DELETE,
                        new HttpEntity<>(spoofedAlphaHeaders),
                        ProblemDetail.class);
        assertThat(cleanupDeniedForLead.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(cleanupDeniedForLead.getBody()).isNotNull();
        assertThat(cleanupDeniedForLead.getBody().getTitle())
                .isEqualTo("Insufficient Role Permissions");
        assertThat(LAST_BACKEND_HEADERS.get()).isNull();

        HttpHeaders e2eHeaders = new HttpHeaders();
        e2eHeaders.setBearerAuth("token-e2e");
        e2eHeaders.set(CorrelationHeaders.TENANT_ID, SPOOFED_TENANT);
        ResponseEntity<String> cleanupAllowedForOperator =
                restTemplate.exchange(
                        "/api/v1/disputes/test-data",
                        HttpMethod.DELETE,
                        new HttpEntity<>(e2eHeaders),
                        String.class);
        assertThat(cleanupAllowedForOperator.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cleanupAllowedForOperator.getBody()).contains("\"deletedCases\":3");
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(QA_E2E_TENANT);

        ResponseEntity<String> currentTenant =
                restTemplate.exchange(
                        "/api/v1/tenants/current",
                        HttpMethod.GET,
                        new HttpEntity<>(e2eHeaders),
                        String.class);
        assertThat(currentTenant.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(currentTenant.getBody()).contains("\"slug\":\"qa-e2e\"");
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(QA_E2E_TENANT);

        ResponseEntity<String> agentAnalytics =
                restTemplate.exchange(
                        "/api/v1/agent/analytics",
                        HttpMethod.GET,
                        new HttpEntity<>(spoofedAlphaHeaders),
                        String.class);
        assertThat(agentAnalytics.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(ALPHA_TENANT);

        ResponseEntity<String> feedbackCandidates =
                restTemplate.exchange(
                        "/api/v1/agent/feedback-candidates",
                        HttpMethod.GET,
                        new HttpEntity<>(spoofedAlphaHeaders),
                        String.class);
        assertThat(feedbackCandidates.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> exportCandidates =
                restTemplate.exchange(
                        "/api/v1/agent/evals/export-candidates",
                        HttpMethod.POST,
                        new HttpEntity<>(e2eHeaders),
                        String.class);
        assertThat(exportCandidates.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(LAST_BACKEND_HEADERS.get().getFirst(CorrelationHeaders.TENANT_ID))
                .isEqualTo(QA_E2E_TENANT);

        ResponseEntity<String> evalsRun =
                restTemplate.exchange(
                        "/api/v1/agent/evals/run",
                        HttpMethod.POST,
                        new HttpEntity<>("{\"includeReviewedCases\":true}", spoofedAlphaHeaders),
                        String.class);
        assertThat(evalsRun.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private static void handleDisputeRequest(HttpExchange exchange) throws IOException {
        HttpHeaders captured = new HttpHeaders();
        exchange.getRequestHeaders().forEach(captured::addAll);
        LAST_BACKEND_HEADERS.set(captured);
        LAST_DISPUTE_QUERY.set(exchange.getRequestURI().getRawQuery());

        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        int status = 200;
        String payload;
        if ("DELETE".equalsIgnoreCase(method) && path.endsWith("/test-data")) {
            payload = "{\"deletedCases\":3,\"deletedEvents\":4}";
        } else if ("POST".equalsIgnoreCase(method) && path.endsWith("/bulk-transition")) {
            payload = "{\"succeeded\":[\"c0000001-0000-4000-8000-000000000001\"],\"failed\":[]}";
        } else if ("POST".equalsIgnoreCase(method)) {
            BACKEND_POST_COUNT.incrementAndGet();
            boolean fail = FAIL_NEXT_POST.getAndSet(false);
            status = fail ? 503 : 201;
            payload =
                    fail
                            ? "{\"title\":\"Upstream Unavailable\"}"
                            : "{\"id\":\"c0000001-0000-4000-8000-000000000001\",\"state\":\"FILED\"}";
        } else if ("PATCH".equalsIgnoreCase(method)) {
            payload =
                    "{\"id\":\"c0000001-0000-4000-8000-000000000001\",\"state\":\"EVIDENCE_COLLECTION\"}";
        } else {
            payload =
                    path.endsWith("/analytics")
                            ? "{\"totalCases\":4,\"recoveryRate\":0.75}"
                            : "{\"items\":[{\"externalReference\":\"NET-ALPHA-1\"}]}";
        }
        byte[] responseBytes = payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, responseBytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(responseBytes);
        }
    }

    private static HttpEntity<Void> bearerEntity(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return new HttpEntity<>(headers);
    }
}
