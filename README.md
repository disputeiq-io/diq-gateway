# diq-gateway

Edge API gateway handling JWT tenant resolution, per-tenant rate limiting, layered `Idempotency-Key` enforcement, and SSE streaming proxy routes for **DisputeIQ**.

- **Default Port**: `8080`
- **Proxied & Gateway API Endpoints**:
  - `GET /api/v1/session`: Active authenticated tenant session metadata, including normalized `roles` extracted from Keycloak `realm_access.roles` or top-level `roles` JWT claims.
  - `/api/v1/disputes/**`: Dispute filing, listing (`GET /api/v1/disputes`, forwarding pagination and filter query parameters), analytics (`GET /api/v1/disputes/analytics`), case state transitions (`PATCH /api/v1/disputes/{caseId}/state` and `POST /api/v1/disputes/bulk-transition`, enforcing supervisor RBAC for terminal settlement states), QA tenant test-data cleanup (`DELETE /api/v1/disputes/test-data`, requiring `PLATFORM_OPERATOR`), and event queries.
  - `/api/v1/tenants/current`: Verified tenant metadata and quota lookup proxied to `diq-tenant-service` (`DIQ_TENANT_SERVICE_URL`, default `http://localhost:8081`).
  - `/api/v1/documents/**`, `/api/v1/knowledge/**`, `/api/v1/simulator/**`.
  - `/api/v1/notifications/**`: Timeline, DLQ inspection/replay, and live SSE (`GET /api/v1/notifications/stream`).
  - `/api/v1/agent/**`: LangGraph4j triage, analyst review audits (`POST /api/v1/agent/recommendations/{recommendationId}/review`), HITL feedback candidates (`GET /api/v1/agent/feedback-candidates`), AI analytics (`GET /api/v1/agent/analytics`), golden evals (`POST /api/v1/agent/evals/run`, `POST /api/v1/agent/evals/export-candidates`), and SSE Case Copilot streaming (`POST /api/v1/agent/chat/stream`).
  - `GET /api/v1/system/info`: Service & Java 21 virtual-thread telemetry.

## RBAC & Local Dev Tokens

- **Role extraction**: `JwtRoleExtractor` reads Keycloak `realm_access.roles` and top-level `roles` claims and surfaces them via `GET /api/v1/session` (`roles` array).
- **Terminal settlement guard**: `PATCH /api/v1/disputes/{caseId}/state` and `POST /api/v1/disputes/bulk-transition` require `TEAM_LEAD`, `TENANT_ADMIN`, or `PLATFORM_OPERATOR` when transitioning to `WON`, `LOST`, or `EXPIRED`; requests without a supervisor role are rejected with `403 Forbidden` (`application/problem+json`, title `Insufficient Role Permissions`).
- **QA test-data cleanup guard**: `DELETE /api/v1/disputes/test-data` requires `PLATFORM_OPERATOR`; requests without it are rejected with `403 Forbidden`.
- **Local environment tokens (`diq.service.environment=local`)**:
  - `dev-token-alpha`: Alpha tenant (`TEAM_LEAD`, `DISPUTE_ANALYST`)
  - `dev-token-alpha-analyst`: Alpha tenant (`DISPUTE_ANALYST`)
  - `dev-token-beta`: Beta tenant (`TEAM_LEAD`, `DISPUTE_ANALYST`)
  - `dev-token-beta-analyst`: Beta tenant (`DISPUTE_ANALYST`)
  - `dev-token-simulator`: Alpha tenant (`PLATFORM_OPERATOR`, `TEAM_LEAD`, `DISPUTE_ANALYST`)
  - `dev-token-e2e`: QA E2E Sandbox tenant `33333333-3333-3333-3333-333333333333` (`PLATFORM_OPERATOR`, `TEAM_LEAD`, `DISPUTE_ANALYST`)

## Build & Verify

```powershell
Set-Location D:\Projects\disputeiq\diq-gateway
.\gradlew.bat check --no-daemon
```
