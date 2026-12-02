# diq-gateway

Edge API gateway handling JWT tenant resolution, per-tenant rate limiting, layered `Idempotency-Key` enforcement, and SSE streaming proxy routes for **DisputeIQ**.

- **Default Port**: `8080`
- **Proxied & Gateway API Endpoints**:
  - `GET /api/v1/session`: Active authenticated tenant session metadata.
  - `/api/v1/disputes/**`: Dispute filing, listing (`GET /api/v1/disputes`, forwarding pagination and filter query parameters), case state transitions (`PATCH /api/v1/disputes/{caseId}/state`), and event queries.
  - `/api/v1/documents/**`, `/api/v1/knowledge/**`, `/api/v1/tenants/**`, `/api/v1/simulator/**`.
  - `/api/v1/notifications/**`: Timeline, DLQ inspection/replay, and live SSE (`GET /api/v1/notifications/stream`).
  - `/api/v1/agent/**`: LangGraph4j triage, analyst review audits (`POST /api/v1/agent/recommendations/{recommendationId}/review`), golden evals, and SSE Case Copilot streaming (`POST /api/v1/agent/chat/stream`).
  - `GET /api/v1/system/info`: Service & Java 21 virtual-thread telemetry.

## Build & Verify

```powershell
Set-Location D:\Projects\disputeiq\diq-gateway
.\gradlew.bat check --no-daemon
```
