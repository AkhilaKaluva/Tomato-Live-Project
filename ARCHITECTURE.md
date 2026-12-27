# Architecture — Tomato Live

## System Diagram

```mermaid
flowchart LR
    C[Customer / Frontend / Swagger] -->|POST /api/orders<br/>Idempotency-Key| API[Spring Boot API]
    C -->|GET /api/orders/:id/track SSE| SSE[TrackingService SseEmitter]
    C -->|POST /api/support/ask| AI[SupportService + SupportTools]
    P[Payment Provider] -->|POST /api/payments/webhook<br/>HMAC-SHA256| API
    R[Rider App] -->|POST /api/riders/:id/location 5s| LOC[RiderLocationStore<br/>Redis GEO / In-Memory]
    R -->|POST /api/riders/:id/offers/:offerId/accept| API
    API -->|AFTER_COMMIT Event| Q[(DispatchQueue)]
    Q --> W[DispatchWorker + 2s Timeout Scanner]
    W -->|Nearest Online Rider| LOC
    W -->|Create 30s Offer| DB[(PostgreSQL / H2)]
    API --> DB
    SSE -->|Live Location + ETA| C
```

## Data Model

- **`actors`**: `id (UUID)`, `role (CUSTOMER | RESTAURANT | RIDER | ADMIN)`, `name`, `lat`, `lng`, `capacity`, `active_orders`, `created_at`
- **`orders`**: `id (UUID)`, `customer_id`, `restaurant_id`, `rider_id`, `status (PLACED | ACCEPTED | READY | PICKED_UP | DELIVERED | CANCELLED)`, `payment_succeeded`, `total`, `idempotency_key`, `pickup_lat/lng`, `delivery_lat/lng`, `eta_seconds`, lifecycle timestamps (`placed_at`, `accepted_at`, `ready_at`, `assigned_at`, `picked_up_at`, `delivered_at`, `cancelled_at`), `version` (`@Version`). Unique constraint on `(customer_id, idempotency_key)`.
- **`dispatch_offers`**: `id (UUID)`, `order_id`, `rider_id`, `status (PENDING | ACCEPTED | EXPIRED | CANCELLED)`, `created_at`, `expires_at` (`+30s`), `version`.
- **`payment_webhook_events`**: `id (String PK)`, `event_type`, `order_id`, `amount`, `processed_at` for webhook idempotency.

## Key Design Decisions & Trade-offs

1. **Double-Assignment & Capacity Safety**:
   - `DispatchService.acceptOffer` runs inside a single `@Transactional` boundary using atomic conditional SQL updates (`WHERE id = :orderId AND status = 'READY' AND rider_id IS NULL` and `WHERE id = :riderId AND active_orders < capacity`).
   - *Trade-off*: Relies on relational row-level atomicity instead of distributed locks, keeping single-deployable operations simple while guaranteeing zero double-assignments under concurrency.
2. **Offer Timeout & Rollover**:
   - Offers expire after 30s. Late acceptance returns `410 Gone`. A scheduled scanner (`@Scheduled(fixedDelay = 2000)`) expires timed-out offers and re-enqueues the order to the next nearest rider (and starts a fresh round if all nearby riders timed out).
   - *Trade-off*: Up to 2s polling jitter on expiration vs. managing per-offer delayed timers.
3. **High-Frequency Location Writes**:
   - 5-second rider pings write to `RiderLocationStore` (Redis `GEOADD` + `SETEX 60s` TTL when `REDIS_HOST` is set, or `ConcurrentHashMap` fallback), bypassing PostgreSQL. Riders silent >60s automatically go offline.
   - *Trade-off*: Ephemeral location state is acceptable because GPS pings refresh every 5s.
4. **Grounded AI Support**:
   - `SupportService` always executes `SupportTools.getOrderSnapshot` and `classifyDelayReason` first against real DB/location state, optionally formatting with Gemini `gemini-2.5-flash` when `GEMINI_API_KEY` is set—never inventing order statuses.
