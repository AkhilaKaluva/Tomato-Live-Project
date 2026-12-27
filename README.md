# Tomato Live — Order Dispatch & Live Tracking Backend

Spring Boot 3.4 (Java 21) backend for high-concurrency order dispatch, live rider location ingestion, SSE real-time tracking with ETA, HMAC-signed payment webhooks, and grounded AI support.

## Architecture

- **Order API (`order/`)**: Idempotent order creation (`Idempotency-Key` + DB unique constraint) and strict state machine (`PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED`, plus `CANCELLED` rules).
- **Async Dispatch Worker (`dispatch/`)**: Decoupled from HTTP requests via `BlockingQueue` + `@TransactionalEventListener(AFTER_COMMIT)`. Offers `READY` orders to the nearest online rider with available capacity. Unaccepted offers expire after 30s and automatically roll over to the next rider.
- **Location Store (`location/`)**: `RiderLocationStore` abstraction using **Redis GEO (`GEOADD` / `GEOSEARCH`) + 60s TTL keys** in production, with an in-memory fallback for local/test runs. Riders silent for >60s are automatically excluded as offline.
- **Realtime Tracking (`tracking/`)**: Server-Sent Events (`GET /api/orders/{id}/track`) streaming live rider coordinates, order status, and recalculated ETA.
- **Payment Webhook (`payment/`)**: `POST /api/payments/webhook` verifies `X-Signature: t=<unix>,v1=<hex HMAC-SHA256>` against raw body bytes, enforces a 300s replay window, and deduplicates events by `id`.
- **AI Support (`support/`)**: `POST /api/support/ask` executes grounded tool calls (`getOrderSnapshot`, `classifyDelayReason`) against real order/location data (and optionally formats via Gemini `gemini-2.5-flash` when `GEMINI_API_KEY` is set) without ever inventing a status.
- **Bonus Features**:
  - **Route Batching**: Riders with `capacity >= 2` can carry multiple orders; `DispatchService` scores riders with a route-proximity bonus for nearby deliveries.
  - **Surge-Aware Assignment**: Dynamically expands search radius under unassigned `READY` order backlog.
  - **Rate Limiting**: `RateLimitFilter` with `X-RateLimit-Limit` and `X-RateLimit-Remaining` headers.

## API & OpenAPI Docs

- **Swagger / OpenAPI UI**: `/docs`
- **SSE Tracking**: `GET /api/orders/{id}/track` (pass `Authorization: Bearer <token>` or `?token=<jwt>` for browser `EventSource`)
- **Eval Hooks** (enabled when `EVAL_HOOKS_ENABLED=true`):
  - `POST /api/eval/actors`
  - `GET /api/riders/{id}/offers`
  - `POST /api/payments/webhook` (`PAYMENT_WEBHOOK_SECRET=whsec_aiopen_r2_test`)

## Walkthrough Design Notes

1. **Preventing Double Assignment & Capacity Overflow**:
   - `acceptOffer` runs in a single `@Transactional` boundary using atomic conditional SQL updates:
     - `UPDATE orders SET rider_id = :riderId ... WHERE id = :orderId AND status = 'READY' AND rider_id IS NULL`
     - `UPDATE actors SET active_orders = active_orders + 1 WHERE id = :riderId AND active_orders < capacity`
   - If either returns `0` rows updated, the transaction rolls back and returns `409 Conflict`.
2. **Late Offer Acceptance (After 30s Timeout)**:
   - `acceptOffer` checks `offer.status == PENDING` and `offer.expiresAt > now`. Expired offers return `410 Gone`, and the scheduled scanner (`@Scheduled(fixedDelay = 2000)`) marks timed-out offers `EXPIRED` and re-enqueues the order for the next nearest rider.
3. **Scaling Location Writes (5s Pings)**:
   - Location pings write directly to Redis `GEOADD` (`O(log N)`) + `SETEX 60s` without touching PostgreSQL, and only broadcast SSE events to subscribers of the rider's active orders.

## Running Locally

```bash
docker compose up --build
```

Run the 200-order / 100-rider simulator:
```bash
java scripts/Simulator.java http://localhost:8080
```
