package io.disputeiq.gateway.application;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Port for forwarding tenant-verified requests to document and notification downstream services.
 */
public interface DownstreamProxyPort {

    ProxyResponse forwardDocument(
            String method,
            String pathAndQuery,
            String body,
            String idempotencyKey,
            String traceparent);

    ProxyResponse forwardNotification(
            String method, String pathAndQuery, String body, String traceparent);

    ProxyResponse forwardKnowledge(
            String method, String pathAndQuery, String body, String traceparent);

    ProxyResponse forwardAgent(String method, String pathAndQuery, String body, String traceparent);

    ProxyResponse forwardSimulator(
            String method, String pathAndQuery, String body, String traceparent);

    ProxyResponse forwardTenant(
            String method, String pathAndQuery, String body, String traceparent);

    void streamNotifications(String pathAndQuery, String traceparent, OutputStream target)
            throws IOException;

    void streamAgentChat(String pathAndQuery, String body, String traceparent, OutputStream target)
            throws IOException;

    record ProxyResponse(
            int statusCode, String contentType, String idempotentReplayed, String body) {}
}
