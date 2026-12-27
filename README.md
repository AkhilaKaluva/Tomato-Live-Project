# Tomato Live — Order Dispatch & Live Tracking Backend

Spring Boot 3.4 (Java 21) backend + interactive console for high-concurrency order dispatch, live rider location ingestion, SSE real-time tracking with ETA, HMAC-signed payment webhooks, and grounded AI support.

- **Live Console**: `/`
- **Swagger / OpenAPI Docs**: `/docs`
- **Architecture & Data Model**: [ARCHITECTURE.md](ARCHITECTURE.md)

## Setup & Environment

1. Copy `.env.example` to `.env` (or set environment variables directly):
   ```bash
   cp .env.example .env
   ```
2. Run locally with PostgreSQL + Redis:
   ```bash
   docker compose up --build
   ```
3. Run the 200-order / 100-rider simulator:
   ```bash
   java scripts/Simulator.java http://localhost:8080
   ```

## Test Logins & Auth

- **Quick Seed (Eval Hook)**: `POST /api/eval/actors` (enabled via `EVAL_HOOKS_ENABLED=true`) generates `CUSTOMER`, `RESTAURANT`, and `RIDER` IDs with ready-to-use JWTs.
- **Manual Actor Creation**: `POST /api/auth/actors` creates an actor for any role (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`) and returns a JWT token.
- **Webhook Secret**: `whsec_aiopen_r2_test` (`PAYMENT_WEBHOOK_SECRET`).

## Feature Status

| Feature | Status | Notes |
|---|---|---|
| M1 Auth, Roles, Validation, `/docs` | Done | Stateless JWT, `@Valid`, unified `ApiError` |
| M2 Order State Machine & Idempotency | Done | `Idempotency-Key` + DB unique constraint |
| M3 Rider Locations & 60s Offline | Done | Redis GEO + 60s TTL (in-memory fallback) |
| M4 Async Dispatch & Concurrency Safety | Done | `BlockingQueue` + atomic SQL + 30s timeout |
| M5 Live SSE Tracking & ETA | Done | `GET /api/orders/{id}/track` |
| M6 Signed Payment Webhook | Done | Raw-body HMAC-SHA256, 300s replay window, idempotent |
| M7 Grounded AI Support | Done | `POST /api/support/ask` via tool calls + delay classifier |
| G1 Integration & Race Tests | Done | `TomatoLiveIntegrationTest` (3/3 passing) |
| G2 200-Order / 100-Rider Simulator | Done | `scripts/Simulator.java` |
| Bonus: Batching, Surge, Rate Limit | Done | Route-corridor scoring, surge radius, `RateLimitFilter` |

## AI Usage Log

- Used an AI coding assistant (Antigravity) to scaffold the Spring Boot 3.4 modular structure, JPA entities, HMAC webhook verification, SSE tracking service, integration tests, and the single-page dispatch console (`src/main/resources/static/index.html`).
- All generated code was reviewed, compiled, and verified against integration tests (`mvn test` via Docker) and live end-to-end API smoke tests on Render.
