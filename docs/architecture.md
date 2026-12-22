# Architecture

This document describes how the **Online Book Store API** is designed and how the pieces fit. For run commands, see the [root README](../README.md).

The running system is a **modular monolith**: one Spring Boot process, one MySQL schema, Redis for rate limits and JWT blacklist. Microservices are a **future** extraction (see [migration architecture](https://docs.google.com/document/d/1bwmTn3vxKs7sEFADCC9FQgNtdjz95xSuztoZFLtYUrE/edit?usp=sharing)). Do not split checkout’s stock lock until Catalog owns reserve/release.

---

## 1. What the system does

A REST API for a bookstore with:

- Buyer accounts (`ROLE_USER`) and admin (`ROLE_ADMIN`)
- Catalog (books, ISBN, price, stock)
- Cart (soft stock check)
- Checkout that **reserves** stock under a pessimistic lock
- Payments (Paystack or mock) with idempotency, signed webhooks, and a verify fallback
- Unpaid-order expiration that restores stock

There is no storefront UI in this repo. Clients send JSON and a `Authorization: Bearer` access token.

---

## 2. Runtime picture

```text
Client
  → RateLimitFilter     (Bucket4j, per IP, Redis/Caffeine)
  → JwtFilter           (Bearer JWT, jti blacklist, load UserPrincipal)
  → SecurityFilterChain
  → Controller → Service → Spring Data JPA → MySQL
  → PaymentProvider     (mock XOR paystack, Spring @ConditionalOnProperty)
```

**Local Compose:** MySQL 8, Redis 7, app (`:8080`), Prometheus (`:9090`), Grafana (`:3001`).

**AWS staging (when applied):** public ALB → ECS Fargate (private app subnets) → RDS MySQL + ElastiCache Redis (private data subnets). Secrets Manager for JWT, DB password, Paystack, GHCR pull. CloudWatch logs + dashboard `bookstore-staging`. Staging was **destroyed** after the last lab; NAT is the main cost if you re-apply.

---

## 3. Request pipeline and security

### Public vs authenticated

Configured in `SecurityConfig`:

| Access | Paths |
|--------|--------|
| Permit all | `/api/auth/register`, `/login`, `/refresh`; `GET /api/books/**`; `/actuator/health`, `/info`; `POST /api/payments/webhook/**`; Swagger if `security.swagger-public=true`; Prometheus if `security.actuator.prometheus-public=true` else `ADMIN` |
| `ROLE_ADMIN` | `/api/admin/**` |
| Authenticated | everything else (cart, orders, payment intent) |

CSRF is **off** because sessions are `STATELESS` and auth is Bearer JWT (not cookies). CORS origins come from `cors.allowed-origins`.

### Login

`UserService.login`:

1. Normalize username (trim, lowercase)
2. `accountLockService.checkNotLocked` (fail fast before BCrypt)
3. `authenticationManager.authenticate(UsernamePasswordAuthenticationToken)`
4. `DaoAuthenticationProvider` + `SpringUserDetailsServiceAdapter` → `UserDetailsServiceImpl` → `UserPrincipal.from(user)`
5. BCrypt match (`strength` default 12)
6. On success: clear lock counters, issue access JWT, persist refresh token (`createRefreshToken(principal.getUser())` — no second user lookup)
7. On `BadCredentials`: increment failures; lock after N attempts (default 5 / 15 minutes)

`UserPrincipal` implements Spring `UserDetails` and **keeps the JPA `User`** so login/refresh reuse the loaded entity.

### JWT

`Jwtutil`: HS256, secret `JWT_SECRET` (hex ≥ 32 bytes). Claims: `sub` = username, `jti` = UUID, `iat`, `exp`. Access default 15 minutes. **Role is not in the JWT**; `JwtFilter` reloads the user for authorities.

Refresh tokens live in MySQL (UUID, default 7 days). Reuse of a used refresh token **revokes all sessions** (theft detection). Logout blacklists access `jti` in Redis (prod) or Caffeine (local/test) for remaining TTL.

There are two types named `UserDetailsService`: the app interface `com.bookstore.service.UserDetailsService` and Spring’s. The adapter implements Spring’s and delegates.

---

## 4. Domain model

`BaseEntity`: `id` (identity), `created_at`, `updated_at`.

| Entity | Table | Notes |
|--------|--------|--------|
| `User` | `user` | username/email unique; `ROLE_USER` / `ROLE_ADMIN` |
| `Book` | `books` | ISBN unique; `stockQuantity` |
| `Cart` / `CartItem` | `carts` / `cart_items` | one cart per user at register |
| `Order` / `OrderItem` | `orders` / `order_items` | `priceAtPurchase` snapshot |
| `Payment` | `payments` | unique `idempotency_key`; `authorization_url` |
| `RefreshToken` | (security) | rotation + reuse detection |
| `LoginAttempt` | (security) | lockout counters |

**Order status:** `PENDING`, `PENDING_PAYMENT`, `PAYMENT_FAILED`, `CONFIRMED`, `SHIPPED`, `DELIVERED`, `CANCELLED`. New checkout orders start `PENDING_PAYMENT`. Transitions are constrained in `OrderServiceImpl`.

**Payment status:** `INITIATED`, `REQUIRES_ACTION`, `SUCCEEDED`, `FAILED`, `CANCELLED`, `REFUNDED`.

Schema is **Flyway only** (`V1`–`V8`). Hibernate `ddl-auto=validate`. Deploying an image without V6/V7 against a new DB (or the reverse) fails boot (`orders.status` VARCHAR vs ENUM). See [docker-schema.md](./docker-schema.md).

---

## 5. Checkout (consistency)

`OrderServiceImpl.checkout(userId)` is `@Transactional`:

1. Load cart lines with books
2. **Sort by `bookId`** (same lock order → fewer deadlocks)
3. For each line: `bookRepository.findByIdForUpdate` → validate quantity
4. Persist `Order` + `OrderItem`s, decrement `stockQuantity`, delete cart items

Cart add only does a **soft** stock check. The hard lock is checkout.

If payment never completes, `UnpaidOrderExpirationJob` (default every 5 minutes) processes `PENDING_PAYMENT` older than `payment.intent-ttl-minutes` (45):

- If a payment exists, ask the provider `confirmPayment` first (webhook fallback)
- Paid → `SUCCEEDED` / `CONFIRMED`
- Not paid → cancel payment + order, **restore stock**
- Provider error → skip (do not release stock)

`reopenForPayment` re-reserves stock after `PAYMENT_FAILED`. `cancelUnpaid` is idempotent.

This transaction is the **baseline** the migration plan must not weaken until Catalog exposes reserve/release.

---

## 6. Payments

`PaymentProvider`: `createIntent`, `parseAndVerifyWebhook`, `confirmPayment`, `refund`.

Only **one** implementation is a Spring bean:

- `payment.provider=mock` → `MockPaymentProvider` (secret header `X-Webhook-Secret`)
- `payment.provider=paystack` → `PaystackPaymentProvider` (HMAC `X-Paystack-Signature`, initialize + verify HTTP APIs)

`PaymentServiceImpl.createIntent`:

- Requires `Idempotency-Key`
- Reuses payment if the same key exists, or an active `INITIATED` / `REQUIRES_ACTION` row for the order
- Order must be `PENDING_PAYMENT` (or `PAYMENT_FAILED` after reopen)
- Webhook matches payment by **idempotency key = provider reference**

Paystack requires **HTTPS** webhook URLs. HTTP-only ALB: use `GET /api/payments/verify/{reference}` after the buyer finishes checkout.

Scripts `e2e-smoke.sh` and `e2e-checkout.js` always send `"provider":"mock"`.

---

## 7. HTTP API map

| Area | Controller | Base |
|------|------------|------|
| Auth | `AuthController` | `/api/auth` register, login, refresh, logout, logout-all |
| Books | `BookController` | `GET /api/books`; admin CRUD `/api/admin/books` |
| Cart | `CartController` | `/api/cart` |
| Orders | `OrderController` | `/api/orders` checkout, list, get |
| Payments | `PaymentController` | `/api/payments` intent, webhook, order, verify |
| Admin orders | `AdminOrderController` | `/api/admin/orders` |
| Admin payments | `AdminPaymentController` | `/api/admin/payments` (+ refund) |

DTOs live under `dto/request` and `dto/response`. Checkout JSON uses **`orderId`**, not `id`. Add-to-cart success is **201**.

---

## 8. Observability and quality

**Metrics (`BookstoreMetrics`):** checkouts, payment intents, webhooks, unpaid expirations, refunds. HTTP histograms for Prometheus p95.

**Local:** scrape `/actuator/prometheus` (open in dev). Grafana dashboard `monitoring/grafana/dashboards/bookstore.json`.

**AWS:** CloudWatch ALB/ECS/RDS/Redis dashboard (not Micrometer). Prod Prometheus endpoint is ADMIN-only.

**Tests:** `src/test/java` — controllers (MockMvc), auth/lockout, JWT filter, rate limit, payments, order expiration. CI runs `./mvnw clean verify` against MySQL + Redis service containers, then **Trivy** filesystem scan (fail HIGH/CRITICAL).

**Load:** [load-testing.md](./load-testing.md). Raise rate limits only for the k6 window.

---

## 9. CI/CD and AWS

[`.github/workflows/ci-cd.yml`](../.github/workflows/ci-cd.yml):

- `build-and-test` on push/PR
- `security-scan` (Trivy SARIF)
- `build-image` push to GHCR (`:staging-latest` on `develop`, `:latest` on `main`)
- `deploy-staging` / `deploy-production` are **`if: false`** until secrets/vars and a live cluster exist

Terraform: `infra/modules/{network,data,alb,ecs,monitoring}` + `infra/envs/staging`. ECS service `lifecycle.ignore_changes = [task_definition]` so CI (or a manual `update-service`) owns the running image. After apply, force a new deployment if env/image changed.

Private RDS: do not open 3306 to the internet; use a task in app subnets for SQL.

---

## 10. Scaling and extraction (intent, not current runtime)

**Scale the monolith first:** more ECS tasks + autoscaling, larger RDS, Redis cache on `GET /api/books`, split rate limits (catalog vs auth/checkout). One Fargate task + `db.t4g.micro` is a lab ceiling (~10 mock checkouts/s in tests), not Black Friday.

**Extract later (Google Doc gates):** Payment over **HTTP** first (own DB, no Kafka) → Kafka payment outcomes with outbox → Catalog reserve/release → checkout saga → Identity + JWKS/gateway → Cart last.

Until then, packages still share one database. `OrderServiceImpl` still injects `BookRepository`.

---

## 11. Design decisions worth remembering

| Decision | Why |
|----------|-----|
| Flyway + `validate` | MySQL ENUMs and prod safety; Hibernate `update` is unreliable |
| Pessimistic stock lock + sorted ids | No oversell; fewer deadlocks |
| JWT + refresh in DB | Stateless API; revoke/rotate/theft detection |
| Redis rate limit + blacklist | Works across multiple app instances |
| Mock XOR Paystack | Local/k6 vs real test money |
| Idempotency key | Safe payment retries |
| Verify fallback | Webhooks need HTTPS; staging may not have a domain |
| CSRF off | Bearer tokens, not cookie sessions |

---

## 12. Related files

| Path | Role |
|------|------|
| `BookstoreApplication.java` | Boot entry |
| `config/SecurityConfig.java` | Filter chain, CORS, CSRF |
| `service/UserService.java` | Register/login/refresh/logout |
| `service/serviceImpl/OrderServiceImpl.java` | Checkout + stock |
| `service/serviceImpl/PaymentServiceImpl.java` | Intent, webhook, expire |
| `payment/PaymentProvider.java` | Provider SPI |
| `filter/JwtFilter.java` / `RateLimitFilter.java` | Per-request security |
| `job/UnpaidOrderExpirationJob.java` | Stock release / verify fallback |
| `src/main/resources/db/migration/` | Schema history |
