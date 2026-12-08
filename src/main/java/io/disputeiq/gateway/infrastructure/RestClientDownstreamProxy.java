package io.disputeiq.gateway.infrastructure;

import io.disputeiq.gateway.application.DownstreamProxyPort;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.web.CorrelationHeaders;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Blocking virtual-thread HTTP proxy adapter for document and notification downstream services. */
@Component
public class RestClientDownstreamProxy implements DownstreamProxyPort {

    private final RestClient documentClient;
    private final RestClient knowledgeClient;
    private final RestClient agentClient;
    private final RestClient notificationClient;
    private final RestClient simulatorClient;
    private final RestClient tenantClient;
    private final String notificationBaseUrl;
    private final String agentBaseUrl;
    private final HttpClient streamingClient;

    public RestClientDownstreamProxy(GatewayProperties properties, RestClient.Builder builder) {
        this.documentClient = builder.baseUrl(properties.documentServiceUrl()).build();
        this.knowledgeClient = builder.baseUrl(properties.knowledgeServiceUrl()).build();
        this.agentClient = builder.baseUrl(properties.agentServiceUrl()).build();
        this.notificationClient = builder.baseUrl(properties.notificationServiceUrl()).build();
        this.simulatorClient = builder.baseUrl(properties.simulatorServiceUrl()).build();
        this.tenantClient = builder.baseUrl(properties.tenantServiceUrl()).build();
        this.notificationBaseUrl = stripTrailingSlash(properties.notificationServiceUrl());
        this.agentBaseUrl = stripTrailingSlash(properties.agentServiceUrl());
        this.streamingClient =
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @Override
    public ProxyResponse forwardDocument(
            String method,
            String pathAndQuery,
            String body,
            String idempotencyKey,
            String traceparent) {
        return forward(documentClient, method, pathAndQuery, body, idempotencyKey, traceparent);
    }

    @Override
    public ProxyResponse forwardNotification(
            String method, String pathAndQuery, String body, String traceparent) {
        return forward(notificationClient, method, pathAndQuery, body, null, traceparent);
    }

    @Override
    public ProxyResponse forwardKnowledge(
            String method, String pathAndQuery, String body, String traceparent) {
        return forward(knowledgeClient, method, pathAndQuery, body, null, traceparent);
    }

    @Override
    public ProxyResponse forwardAgent(
            String method, String pathAndQuery, String body, String traceparent) {
        return forward(agentClient, method, pathAndQuery, body, null, traceparent);
    }

    @Override
    public ProxyResponse forwardSimulator(
            String method, String pathAndQuery, String body, String traceparent) {
        return forward(simulatorClient, method, pathAndQuery, body, null, traceparent);
    }

    @Override
    public ProxyResponse forwardTenant(
            String method, String pathAndQuery, String body, String traceparent) {
        return forward(tenantClient, method, pathAndQuery, body, null, traceparent);
    }

    @Override
    public void streamNotifications(String pathAndQuery, String traceparent, OutputStream target)
            throws IOException {
        HttpRequest.Builder reqBuilder =
                HttpRequest.newBuilder().uri(URI.create(notificationBaseUrl + pathAndQuery)).GET();
        streamSse(reqBuilder, traceparent, target, "Interrupted while streaming notifications");
    }

    @Override
    public void streamAgentChat(
            String pathAndQuery, String body, String traceparent, OutputStream target)
            throws IOException {
        String effectiveBody = (body == null || body.isBlank()) ? "{}" : body;
        HttpRequest.Builder reqBuilder =
                HttpRequest.newBuilder()
                        .uri(URI.create(agentBaseUrl + pathAndQuery))
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                        .POST(
                                HttpRequest.BodyPublishers.ofString(
                                        effectiveBody, StandardCharsets.UTF_8));
        streamSse(reqBuilder, traceparent, target, "Interrupted while streaming copilot reply");
    }

    private void streamSse(
            HttpRequest.Builder reqBuilder,
            String traceparent,
            OutputStream target,
            String interruptedMessage)
            throws IOException {
        String verifiedTenant = TenantContext.require().toString();
        reqBuilder.header(CorrelationHeaders.TENANT_ID, verifiedTenant);
        if (traceparent != null && !traceparent.isBlank()) {
            reqBuilder.header(CorrelationHeaders.TRACEPARENT, traceparent);
        }
        try {
            HttpResponse<InputStream> response =
                    streamingClient.send(
                            reqBuilder.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream stream = response.body()) {
                byte[] buffer = new byte[1024];
                int read;
                while ((read = stream.read(buffer)) != -1) {
                    target.write(buffer, 0, read);
                    target.flush();
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException(interruptedMessage, ex);
        }
    }

    public static ResponseEntity<String> toResponseEntity(ProxyResponse response) {
        ResponseEntity.BodyBuilder builder =
                ResponseEntity.status(response.statusCode())
                        .contentType(MediaType.parseMediaType(response.contentType()));
        if (response.idempotentReplayed() != null && !response.idempotentReplayed().isBlank()) {
            builder.header(CorrelationHeaders.IDEMPOTENT_REPLAYED, response.idempotentReplayed());
        }
        return builder.body(response.body());
    }

    private ProxyResponse forward(
            RestClient client,
            String method,
            String pathAndQuery,
            String body,
            String idempotencyKey,
            String traceparent) {
        String verifiedTenant = TenantContext.require().toString();
        RestClient.RequestBodySpec spec =
                client.method(HttpMethod.valueOf(method))
                        .uri(pathAndQuery)
                        .headers(
                                headers -> {
                                    headers.set(CorrelationHeaders.TENANT_ID, verifiedTenant);
                                    addIfPresent(
                                            headers,
                                            CorrelationHeaders.IDEMPOTENCY_KEY,
                                            idempotencyKey);
                                    addIfPresent(
                                            headers, CorrelationHeaders.TRACEPARENT, traceparent);
                                });
        if ("POST".equalsIgnoreCase(method) && body != null && !body.isBlank()) {
            spec.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        return spec.exchange(
                (req, res) -> {
                    MediaType contentType = res.getHeaders().getContentType();
                    String mediaTypeValue =
                            contentType != null
                                    ? contentType.toString()
                                    : MediaType.APPLICATION_JSON_VALUE;
                    String replayed =
                            res.getHeaders().getFirst(CorrelationHeaders.IDEMPOTENT_REPLAYED);
                    String responseBody =
                            new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    return new ProxyResponse(
                            res.getStatusCode().value(), mediaTypeValue, replayed, responseBody);
                });
    }

    private static void addIfPresent(HttpHeaders headers, String name, String value) {
        if (value != null && !value.isBlank()) {
            headers.set(name, value);
        }
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
