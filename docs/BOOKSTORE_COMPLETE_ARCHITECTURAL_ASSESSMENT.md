# Online Bookstore — complete architectural assessment

Document version: 1.0
Assessment date: 2026-12-17
Git branch: `develop`
HEAD: `d37b33c7ae14401fa9fcc345ac8a150674e90e53`

This file concatenates the discovery set. The working tree, including uncommitted notification and resilience code, is the system under assessment. HEAD does not contain all of those files.

Scope: source, Flyway, tests, Compose, Terraform, and CI. Generated build output and dependency caches were excluded. Secret values were not copied.

Limitations: Paystack client timeout values were not fully traced. AWS was not queried. Coverage percentages were not computed. Older files in `docs/` were not treated as the implementation where they disagree with code.

Sections 00 through 21 are complete in `docs/architecture-discovery/`.

## Table of contents

- [00-executive-summary.md](architecture-discovery/00-executive-summary.md)
- [01-repository-structure.md](architecture-discovery/01-repository-structure.md)
- [02-business-capabilities.md](architecture-discovery/02-business-capabilities.md)
- [03-end-to-end-workflows.md](architecture-discovery/03-end-to-end-workflows.md)
- [04-domain-and-database.md](architecture-discovery/04-domain-and-database.md)
- [05-transactions-and-consistency.md](architecture-discovery/05-transactions-and-consistency.md)
- [06-security-and-identity.md](architecture-discovery/06-security-and-identity.md)
- [07-api-inventory.md](architecture-discovery/07-api-inventory.md)
- [08-external-integrations.md](architecture-discovery/08-external-integrations.md)
- [09-resilience-boundary-matrix.md](architecture-discovery/09-resilience-boundary-matrix.md)
- [10-event-driven-architecture.md](architecture-discovery/10-event-driven-architecture.md)
- [11-monitoring-and-itsm.md](architecture-discovery/11-monitoring-and-itsm.md)
- [12-infrastructure-and-deployment.md](architecture-discovery/12-infrastructure-and-deployment.md)
- [13-testing-and-quality.md](architecture-discovery/13-testing-and-quality.md)
- [14-non-functional-requirements.md](architecture-discovery/14-non-functional-requirements.md)
- [15-architectural-decisions.md](architecture-discovery/15-architectural-decisions.md)
- [16-current-state-diagrams.md](architecture-discovery/16-current-state-diagrams.md)
- [17-future-state-diagrams.md](architecture-discovery/17-future-state-diagrams.md)
- [18-gap-analysis.md](architecture-discovery/18-gap-analysis.md)
- [19-implementation-roadmap.md](architecture-discovery/19-implementation-roadmap.md)
- [20-open-questions.md](architecture-discovery/20-open-questions.md)
- [21-source-evidence-index.md](architecture-discovery/21-source-evidence-index.md)


---

# 00 — Executive project overview

## Purpose

The repository implements an online bookstore REST API. A customer can register, browse books, keep a cart, check out, pay through a payment provider, and read in-app notifications. An administrator can manage books, move orders through fulfillment states, list payments, and refund a succeeded payment.

No separate business-requirements document was found in the repository. The capabilities below are inferred from controllers, services, and Flyway migrations. They are not an approved product specification.

## Business problem inferred from the code

The application sells a catalogue of books to authenticated customers, collects payment before fulfillment, and records the outcome in MySQL. Stock is reduced at checkout and restored if payment fails, the unpaid order expires, the order is cancelled, or a confirmed order is refunded.

## Business capabilities present in code

Implemented: registration, login, refresh, logout, account lockout, IP rate limiting, book catalogue with string author and category, cart, checkout with pessimistic stock locks, order listing and admin status changes, Paystack or mock payment intents, webhooks, client verification, refunds, unpaid-order expiration, in-app notifications after registration, actuator metrics.

Not found: customer profile update, password reset, email delivery, author or category entities, wishlists, reviews, shipping addresses, tax, WebSockets, message brokers, MFA, external identity providers.

## Intended users inferred from roles

| Role | Evidence | Observed responsibilities |
|---|---|---|
| Anonymous | `SecurityConfig` permits register, login, refresh, `GET /api/books/**`, payment webhooks | Browse catalogue, create an account, start a session, deliver a provider webhook |
| `ROLE_USER` | `UserService.register` always assigns `User.Role.ROLE_USER` | Cart, checkout, own orders, own payments, own notifications |
| `ROLE_ADMIN` | `/api/admin/**` requires `ADMIN` | Books CRUD and stock, all orders and status changes, payment list and refund |

There is no self-service path that promotes a user to admin. How the first admin is created is not implemented in application code. Uncertainty: operations may insert the role directly in MySQL.

## Maturity

Version in `pom.xml` is `0.1.0`. The runtime is one Spring Boot 3.5.14 process on Java 17. CI builds and tests on push to `main` and `develop`. AWS deploy jobs exist in `.github/workflows/ci-cd.yml` and are gated by `DEPLOY_TO_AWS: 'false'`. Terraform under `infra/envs/staging` describes VPC, RDS, ElastiCache, ALB, and ECS. That stack is infrastructure source, not proof that a staging environment is currently running. A prior session note recorded that staging had been destroyed; this assessment did not query AWS.

Uncommitted work on `develop` adds notifications, Resilience4j retries, and related tests. Those files are part of the working tree and are absent from HEAD `d37b33c7ae14401fa9fcc345ac8a150674e90e53`.

## Architectural style

**Modular monolith.** One deployable (`online-bookstore`) owns identity, catalogue, cart, orders, payments, and notifications. Packages separate those concerns, and they share one Spring context, one MySQL schema, and one security filter chain.

It is not a microservice system. `src/config-server` and `src/discovery-server` are separate Maven projects. The root `pom.xml` does not build them. The bookstore application does not import Spring Cloud Config or register with Eureka. They are unused scaffolding.

It is not distributed at runtime except for MySQL, Redis, and the payment provider HTTP API.

## Boundaries

| Boundary | What crosses it |
|---|---|
| HTTP clients | JSON REST on the servlet port (`SERVER_PORT`, default 8080) |
| MySQL | JPA and Flyway. Profiles `dev`, `prod`, `test`, `it` |
| Redis | Production token blacklist only (`RedisTokenBlacklist`, `@Profile("prod")`). Lettuce is on the classpath for every profile because of `spring-boot-starter-data-redis` |
| Paystack HTTPS | `PaystackPaymentProvider` when `payment.provider=paystack` |
| Mock provider | `MockPaymentProvider` when the provider name is `mock`. No network |
| Prometheus / Grafana | Optional Compose services scraping `/actuator/prometheus` |
| AWS | Terraform and a disabled CI deploy job only |

## Environments found in configuration

| Profile | File | Role |
|---|---|---|
| default | `application.properties` | Shared settings. Imports optional `.env`. Does not set the datasource URL |
| `dev` | `application-dev.properties` | Local MySQL, Flyway, Redis health disabled, Swagger exposed |
| `prod` | `application-prod.properties` | Required DB and JWT settings, TLS datasource URL, Swagger off, Prometheus not public |
| `test` | `src/test/resources/application-test.properties` | CI and local unit/integration tests against MySQL `bookstore_test` |
| `it` | `src/test/resources/application-it.properties` | Testcontainers MySQL for notification integration tests |

`SecurityConfig` and `AsyncConfig` both declare `@EnableScheduling`.

## Technologies confirmed in `pom.xml`

Java 17, Spring Boot 3.5.14 (web, data-jpa, security, validation, data-redis, actuator, test), MySQL connector, Flyway (via Boot), JJWT 0.11.5, Bucket4j Caffeine 8.7.0, Caffeine, Resilience4j Retry 2.3.0, springdoc 2.8.17, Lombok, Micrometer through Actuator, Testcontainers MySQL for tests. No Spring Retry, no Resilience4j Spring Boot starter, no AMQP, no WebSocket starter, no mail starter, no Spring Cloud.

## Patterns in the code

- Layered controller → service → repository.
- Stateless JWT access tokens plus opaque refresh tokens in MySQL.
- Pessimistic write locks on book stock and login-attempt rows.
- Payment idempotency key unique in MySQL.
- One Spring application event, `UserRegisteredEvent`, handled after commit on a dedicated executor.
- Programmatic Resilience4j retries. Only welcome-notification creation calls `RetryExecutor`.
- Provider port `PaymentProvider` with Paystack and mock adapters.

## Strengths

- Checkout locks books in id order and checks stock before decrement (`OrderServiceImpl.checkout`, lines 71–96).
- Payment success is confirmed with the provider before an order is marked paid (`PaymentServiceImpl.handleWebhook`, lines 160–168).
- Idempotent webhook replay for terminal payment statuses (lines 154–158).
- Registration and cart creation share one transaction; the welcome notification uses `REQUIRES_NEW` after commit, so a notification failure does not roll back the account.
- Flyway is the schema authority (`ddl-auto=validate`).
- Open session in view is off (`spring.jpa.open-in-view=false`).

## Limitations

- Stock is taken at checkout, before payment. A crash after commit and before a payment row exists leaves stock held until the expiration job.
- `createIntent` calls Paystack inside the database transaction (`PaymentServiceImpl` lines 104–122).
- Refunds call the provider inside the transaction and then cancel the order (lines 300–316). A provider success followed by a local rollback can refund money without a local `REFUNDED` status.
- `PATCH /api/v1/notifications/{id}/read` passes arguments to `markAsRead` in the wrong order (`NotificationController` lines 96–107). Covered by a failing test.
- Notifications have no unique key on recipient, type, and reference. Concurrent creates of the same linked notification can both commit. Covered by a failing test.
- Payment-verification and inventory-read retry policies are registered and unused.
- Rate limiting is in-process Caffeine even when the blacklist is Redis.
- No correlation id, tracing, or alert rules.
- No customer notification for payment or order state. Only registration publishes an event.

---

# 01 — Repository structure

Working tree on `develop` at HEAD `d37b33c`. Untracked and modified paths are part of this assessment.

## Meaningful tree

```text
online_book_store/
├── pom.xml                          # single application module
├── Dockerfile
├── docker-compose.yml               # mysql, redis, app, prometheus, grafana
├── .github/workflows/ci-cd.yml
├── src/main/java/com/bookstore/     # monolith
├── src/main/resources/              # properties, Flyway V1–V9
├── src/test/java/com/bookstore/
├── src/config-server/               # separate Maven project, not in root build
├── src/discovery-server/            # separate Maven project, not in root build
├── config-repo/                     # sample config for the unused config server
├── infra/                           # Terraform staging (network, data, alb, ecs, monitoring)
├── monitoring/                      # Prometheus scrape and Grafana provisioning
├── scripts/
├── docs/                            # older docs plus this discovery set
└── global-bundle.pem                # present; not inspected or copied
```

Generated `target/` and Terraform provider caches were not analyzed.

## Monolith packages

| Package | Purpose | Active? | Main types | Depends on | Consumed by |
|---|---|---|---|---|---|
| `controller` | HTTP | Active | 8 controllers | services, security principal | clients |
| `service` / `serviceImpl` | use cases | Active | User, Book, Cart, Order, Payment, Notification, lock, refresh | repositories, providers | controllers, jobs, listeners |
| `repository` | persistence | Active | 10 Spring Data interfaces | entities | services |
| `entity` | JPA model | Active | 10 entities, `BaseEntity` | — | repositories |
| `dto.request` / `dto.response` | API contracts | Active | Register, cart, book, order, payment, notification | — | controllers |
| `security` | JWT, principal, blacklist | Active | `Jwtutil`, `JwtFilter`, `UserPrincipal`, Caffeine and Redis blacklists | config | filter chain |
| `filter` | JWT and rate limit | Active | `JwtFilter`, `RateLimitFilter` | security, Bucket4j | servlet chain |
| `payment` | provider port | Active | `PaymentProvider`, Paystack, mock, registry | Paystack HTTP or none | `PaymentServiceImpl` |
| `config` | Spring beans | Active | Security, async, retry, payment, rate limit, blacklist | properties | context |
| `job` | unpaid expiry | Active | `UnpaidOrderExpirationJob` | `PaymentService` | scheduler |
| `event` / `event.listener` | registration event | Active | `UserRegisteredEvent`, `NotificationEventListener` | retry, welcome attempt | `UserService` |
| `resilience` | programmatic retry | Partially used | `RetryExecutor`, three policies | Resilience4j | listener only |
| `exception` | API errors | Active | `BookstoreException`, classifier, handler | — | services, MVC |
| `metrics` | counters and pool gauge | Active | `BookstoreMetrics`, `NotificationExecutorMonitor` | Micrometer | services, scheduler |
| `enums` | notification type | Active | `NotificationType`, `ReferenceType` | — | notification module |
| `listener` | JPA auditing | Active if present as entity listener | auditing timestamps | — | entities |

`com.bookstore.listener` exists as a directory. Auditing is also expressed on `BaseEntity`. No second event bus lives there.

## Package coupling

- `PaymentServiceImpl` calls `OrderService` for reopen, mark paid, mark failed, and cancel. `OrderServiceImpl` does not call payments. The dependency is one-way.
- `UserService` publishes `UserRegisteredEvent` and does not depend on `NotificationService`. The listener depends on both retry and `WelcomeNotificationAttempt`.
- Controllers do not use repositories. Ownership checks sit in services (`findByIdAndUser_Id`, payment user id comparison).
- `SecurityConfig` enables scheduling as well as `AsyncConfig`. Duplicate `@EnableScheduling` is redundant, not a cycle.
- Two retry configurations exist: `RetryConfig.notiifcationRetry()` (typo in the method name) builds a Resilience4j `Retry` bean that nothing injects, and `ResilienceConfig` builds the registry that `RetryExecutor` uses. Duplicated responsibility.

No Java package cycle was proven by a build tool. The practical coupling hotspot is `PaymentServiceImpl` holding a database transaction across a Paystack call.

## Other modules

| Path | Status | Evidence |
|---|---|---|
| `src/config-server` | Unused by the app | Own `pom.xml`, `@EnableConfigServer`. Root app has no `spring.config.import` of a config server |
| `src/discovery-server` | Unused by the app | `@EnableEurekaServer`. Root app has no Eureka client |
| `config-repo/application.yml` | Sample only | Not loaded by the bookstore process |
| `infra/` | Proposed deployment source | Terraform modules. CI deploy disabled |
| `monitoring/` | Used when Compose is started | Prometheus job and Grafana dashboard provisioning |
| `scripts/` | Operational helpers | Not on the request path |

## Inconsistencies

- API paths mix `/api/auth`, `/api/books`, `/api/cart`, `/api/orders`, `/api/payments` with `/api/v1/notifications` only.
- `UserService` uses `jakarta.transaction.Transactional`. Other services use Spring's `org.springframework.transaction.annotation.Transactional`.
- Order status `PENDING` is in the enum and the admin transition map. Checkout constructs `PENDING_PAYMENT` (`Order` lines 33–36). `PENDING` is not produced by checkout.
- Docs that describe Redis-backed rate limits do not match `RateLimitConfig`, which builds a Caffeine `ProxyManager`.

---

# 02 — Business capability inventory

Status words: **implemented**, **partial**, **configured only**, **unused**, **missing**.

Actors are inferred from security matchers and role checks.

## 1. Registration and account management — implemented

- Objective: create a `ROLE_USER` and an empty cart.
- Actor: anonymous.
- Entry: `POST /api/auth/register` → `AuthController.register` → `UserService.register` (lines 54–86).
- Rules: username and email trimmed and lower-cased; duplicates rejected; password encoded with BCrypt strength 12 (`SecurityConfig` lines 47–68). Bean validation on `RegisterRequest`.
- Flow: exists checks, `saveAndFlush` user, save cart, publish `UserRegisteredEvent`, commit.
- Postcondition: user row, cart row, event after commit.
- Failure: duplicate key becomes `DuplicateResourceException`. No profile update, password change, or account deletion endpoint.
- Tests: `UserServiceTest`, `AuthControllerTest`.

## 2. Authentication and authorization — implemented

- Objective: prove a password and establish a stateless principal.
- Entry: `POST /api/auth/login` → `UserService.login` (lines 91–126).
- Flow: `checkNotLocked`, `AuthenticationManager`, `registerSuccess`, JWT access token, refresh token row.
- Failure: `BadCredentialsException` records a failure. Lock check is outside the authentication manager.
- `login` has no `@Transactional`. Lock updates and refresh insert are separate transactions.
- Tests: `UserServiceTest`, `AuthControllerTest`, `SecurityConfigTest`.

## 3. Access and refresh tokens — implemented

- Access token: `Jwtutil.generateAccessToken`, expiry `JWT_ACCESS_TOKEN_EXPIRATION` default 900000 ms. Carries subject and `jti`.
- Refresh token: random opaque value in `refresh_tokens`, unique, expiry `JWT_REFRESH_TOKEN_EXPIRATION` default 7 days.
- Rotation: `UserService.refresh` → `validateRefreshToken` → `rotateRefreshToken`. Reuse of a rotated token revokes the user's tokens (theft handling in `RefreshTokenServiceImpl`). Evidence: test `validateRefreshToken_detectsTokenTheft_revokesAllSessions`.
- Logout blacklists the access `jti` until expiry and deletes the refresh row.
- Logout-all blacklists the current access token and deletes every refresh row for the user. Other devices' access tokens stay valid until expiry because their `jti` values are not stored.
- Cleanup: `RefreshTokenServiceImpl` `@Scheduled(fixedRate = 3_600_000)` deletes expired rows.
- Tests: `RefreshTokenServiceTest`, `JwtutilTest`, `JwtFilterTest`.

## 4. Account locking and rate limiting — implemented, rate limit is local

- Lock: `login_attempts` unique on username, pessimistic lock (`LoginAttemptRepository`). Defaults: 5 failures, 15 minute lock, 24 hour counter reset (`application.properties` lines 26–28). `registeredFailure` uses `noRollbackFor` for credential and lock exceptions so the counter commits.
- Rate limit: `RateLimitFilter` when `security.rate-limiting.enabled` is true (default). Bucket4j Caffeine proxy, key is client IP. Not shared across instances.
- Tests: `AccountLockServiceTest`, `RateLimitFilterTest`.

## 5. User profile management — missing

No controller updates email, password, or role. `User` fields are written only at registration.

## 6. Book catalogue — implemented

- Admin create, update, delete, stock set. Customer and anonymous read.
- Author and category are strings on `books`, not entities. ISBN unique (`V2`).
- Search: `BookRepository.findByFilters` — exact category (case-insensitive), author `LIKE`, search across title, author, ISBN.
- No cache. No availability filter beyond returning `stockQuantity`.
- Stock write uses `findByIdForUpdate`. Catalogue update replaces stock without that lock (`BookServiceImpl.update` lines 86–104).
- Tests: `BookControllerTest`. No dedicated `BookService` unit test was found.

## 7. Inventory — partial

Stock is an integer on `Book`. There is no reservation table. Checkout and reopen decrement under `PESSIMISTIC_WRITE`. Cancel, payment failure, and expiration increment under the same lock. `InventoryRetryPolicy` is unused.

## 8. Shopping cart — implemented

- One cart per user created at registration. `getOrCreateCart` creates another if missing.
- Add sums quantity. Update replaces quantity. Remove and clear delete rows.
- Soft stock check without a lock (`CartServiceImpl.validate`). The hard check is checkout.
- Price is not stored on the cart. Checkout copies `book.price` onto `OrderItem`.
- Tests: `CartControllerTest`. No `CartService` unit test found.

## 9. Checkout — implemented

- `POST /api/orders/checkout` → `OrderServiceImpl.checkout`.
- Locks books in ascending id, checks stock, inserts `orders` as `PENDING_PAYMENT`, inserts items at current price, decrements stock, deletes cart items.
- Does not call the payment provider. Does not create a `payments` row.
- Metrics: `bookstore.orders.checkout`.
- Tests: `OrderControllerTest`. Concurrency of checkout itself was not found as a dedicated test class.

## 10. Order management — implemented

- Customer: list and get own orders.
- Admin: list all, `PATCH /api/admin/orders/{id}/status`.
- Transitions in `OrderServiceImpl` lines 44–49. Cancel restores stock. `DELIVERED` and `CANCELLED` reject further changes. `PENDING_PAYMENT` admin transition allows only `CANCELLED`. Payment success is `markPaid`, not the admin map.
- Tests: `OrderControllerTest`, `AdminOrderControllerTest`.

## 11. Payment initiation — implemented

- `POST /api/payments/intent` requires `Idempotency-Key`.
- Reuses the same key or an active `INITIATED`/`REQUIRES_ACTION` payment.
- `PAYMENT_FAILED` orders are reopened (stock re-reserved) then set to `PENDING_PAYMENT`.
- Provider `createIntent` runs inside the transaction.
- Tests: `PaymentControllerTest`.

## 12. Payment verification — implemented, retry policy unused

- `GET /api/payments/verify/{reference}` checks ownership and `PaymentProvider.confirmPayment`.
- `PaymentVerificationRetryPolicy` is not called from `PaymentServiceImpl`.
- A failed confirm throws 409 and does not change status.

## 13. Payment webhooks — implemented

- `POST /api/payments/webhook/{provider}` is public.
- Provider verifies the signature, then the service loads the payment by idempotency key and, on success, calls `confirmPayment` again before `applySuccess`.
- Terminal payments return the current row.
- Tests: `PaymentControllerTest`.

## 14. Payment reconciliation — partial

There is no batch that asks the provider about every `REQUIRES_ACTION` payment. Recovery is the client verify endpoint, a later webhook, or unpaid-order expiration, which cancels locally without asking the provider whether money was captured. That is a real consistency gap.

## 15. Order cancellation and expiration — implemented

- Admin or refund path: `updateStatus` to `CANCELLED` restores stock.
- Job: `UnpaidOrderExpirationJob` calls `expireStalePendingOrders`. Delay `payment.expiration-fixed-delay-ms` default 300000. TTL `payment.intent-ttl-minutes` default 45. Batch size default 50.
- Expiration cancels only `PENDING_PAYMENT` and restores stock. It does not cancel the provider authorization.
- Tests: `UnpaidOrderExpirationTest` exists. An earlier run in this workspace showed checkout HTTP 500 in that class before expiration logic. Treat that class as present, not as a passing suite, unless re-run. The 2026-12-17 full suite reported `Expire unpaid orders` as 6 tests, 0 failures.

## 16. Refunds — implemented

- `POST /api/admin/payments/{id}/refund`.
- Only `SUCCEEDED` payment on a `CONFIRMED` order. Provider refund, then status `REFUNDED`, then order `CANCELLED` (which restores stock).
- Idempotent if already `REFUNDED`.
- Full refund only (`amountMinorUnits` null).
- Tests: `AdminPaymentControllerTest`.

## 17. Notifications — implemented for registration only

- After registration commit, `NotificationEventListener` runs on `notificationExecutor` and `RetryExecutor.executeVoid("notification-creation", ...)`.
- `WelcomeNotificationAttempt.create` is `REQUIRES_NEW`. Title `Welcome to Bookstore`. `referenceId` null.
- Inbox API under `/api/v1/notifications`.
- No payment or order events. No email. No WebSocket.
- Retry: 3 attempts, 2s wait, only outermost `CannotAcquireLockException` that classifies as `TRANSIENT`.
- Tests: unit and `it` integration classes listed in section 13. Two assertions still fail: PATCH argument order and concurrent duplicate insert.

## 18. Administration — implemented

Book writes, order status, payment list, payment get, refund. All under `/api/admin/**` and `hasAnyRole("ADMIN")`.

## 19. Scheduled jobs — implemented

| Job | Schedule | Work |
|---|---|---|
| `RefreshTokenServiceImpl.cleanupExpiredTokens` | fixed rate 1 hour | delete expired refresh tokens |
| `UnpaidOrderExpirationJob` | fixed delay, default 5 min | expire stale `PENDING_PAYMENT` |
| `NotificationExecutorMonitor` | fixed delay 5 s | publish executor gauges |

No ShedLock or other cluster lock. Two instances would both expire orders. `cancelUnpaid` is idempotent once status is `CANCELLED`, so double expiry is mostly safe. Double refund is not a scheduled path.

## 20. Monitoring — partial

Actuator health, info, prometheus. Custom counters in `BookstoreMetrics`. Executor gauges. Grafana dashboard file under `monitoring/grafana/dashboards`. No Alertmanager rules in the repo. No tracing.

## 21. Configuration management — partial

Profile property files and optional `.env`. Config server project is unused.

## 22. Service discovery — unused

Eureka server project is not a client of the monolith.

## 23. Additional

- OpenAPI via springdoc, public when `security.swagger-public=true`.
- CORS from `cors.allowed-origins`.
- Global exception shapes in `GlobalSecurityExceptionHandler` and the security entry point in `SecurityConfig`.

---

# 03 — End-to-end workflows

The HTTP thread runs the controller and the service transaction unless noted. The only application event is handled on `notificationExecutor` after commit.

## Workflow A — Registration

`AuthController.register` calls `UserService.register`. Bean validation runs first. Username and email are trimmed and lower-cased. Existing username or email is rejected. The password is BCrypt-hashed. `saveAndFlush` writes the user. An empty `Cart` is saved. `UserRegisteredEvent(userId)` is published on that thread. The transaction commits. `NotificationEventListener` then runs on the notification pool, calls `RetryExecutor`, and `WelcomeNotificationAttempt.create` inserts the welcome row in `REQUIRES_NEW`.

Validation returns 400. A duplicate returns 409. A cart failure rolls back the user because both writes share `UserService.register`. A notification failure does not. If the process dies after commit and before the listener runs, the event is lost. There is no outbox.

`UserService` uses `jakarta.transaction.Transactional`. Spring still starts a transaction for that annotation, which is why after-commit tests pass. It is a different import from every other service.

```mermaid
sequenceDiagram
    participant C as Client
    participant A as AuthController
    participant U as UserService
    participant DB as MySQL
    participant L as NotificationEventListener
    participant R as RetryExecutor
    participant W as WelcomeNotificationAttempt
    C->>A: POST /api/auth/register
    A->>U: register
    U->>DB: insert user, insert cart
    U->>U: publish UserRegisteredEvent
    U-->>C: 201 after commit
    Note over L: AFTER_COMMIT, notificationExecutor
    L->>R: executeVoid notification-creation
    R->>W: create REQUIRES_NEW
    W->>DB: insert welcome notification
```

## Workflow B — Login

`checkNotLocked` reads the lock row. `AuthenticationManager` loads the user and checks BCrypt. On success, `registerSuccess` clears failures and `createRefreshToken` inserts a row. The access JWT is signed in memory. On a bad password, `registeredFailure` increments the locked row and may throw `AccountLockedException`. Those exceptions are `noRollbackFor` on the lock service so the counter commits.

`login` itself is not transactional. Lock updates and the refresh insert are separate transactions. A crash after a successful password check and before the refresh insert returns no token. A crash after the refresh insert and before the HTTP write can leave an unused refresh token until expiry or the hourly cleanup.

```mermaid
sequenceDiagram
    participant C as Client
    participant U as UserService
    participant L as AccountLockService
    participant AM as AuthenticationManager
    participant RT as RefreshTokenService
    C->>U: login
    U->>L: checkNotLocked
    U->>AM: authenticate
    alt bad password
        U->>L: registeredFailure
        U-->>C: 401
    else success
        U->>L: registerSuccess
        U->>RT: createRefreshToken
        U-->>C: access JWT and refresh token
    end
```

## Workflow C — Refresh and logout

Refresh validates the opaque token, then rotation marks the old row used and inserts a new one. Presenting a used token revokes that user's refresh tokens. The new access JWT is signed from the user loaded inside the rotation transaction (`UserService` lines 134–136).

Logout blacklists the access `jti` for the remaining TTL and deletes one refresh row. Logout-all blacklists only the presented access token and deletes every refresh row. Other devices keep a valid access token until it expires.

```mermaid
sequenceDiagram
    participant C as Client
    participant U as UserService
    participant RT as RefreshTokenService
    participant BL as TokenBlacklist
    C->>U: POST /api/auth/refresh
    U->>RT: validate then rotate
    RT-->>U: new refresh row
    U-->>C: new access JWT
    C->>U: POST /api/auth/logout
    U->>BL: blacklist jti
    U->>RT: revoke one token
```

## Workflow D — Browse books

`GET /api/books` is public. `BookServiceImpl.findAll` is read-only and calls `BookRepository.findByFilters`. Pagination is Spring `Pageable`. There is no cache and no stock reservation. By-id and by-ISBN loads are single rows.

```mermaid
sequenceDiagram
    participant C as Client
    participant B as BookController
    participant S as BookServiceImpl
    participant DB as MySQL
    C->>B: GET /api/books
    B->>S: findAll
    S->>DB: findByFilters page
    S-->>C: PagedResponse
```

## Workflow E — Cart

The caller is authenticated. `getOrCreateCart` loads or inserts the cart. Add merges quantity. Update replaces it. Both compare quantity to current stock without a lock. Remove and clear delete item rows. The cart row remains. `CartResponse` prices come from the live book price, not a snapshot.

```mermaid
sequenceDiagram
    participant C as Client
    participant CT as CartController
    participant S as CartServiceImpl
    participant DB as MySQL
    C->>CT: POST /api/cart/items
    CT->>S: addItem
    S->>DB: lock-free stock read
    S->>DB: insert or update cart_items
    S-->>C: CartResponse
```

## Workflow F — Checkout

One Spring transaction. Load the cart and items with books. Sort by book id. `findByIdForUpdate` each book. Reject insufficient stock. Sum `price * quantity`. Insert the order as `PENDING_PAYMENT`. Insert items at that price. Decrement stock. Delete cart items. Commit. There is no payment call and no `payments` row.

The cart contents are gone after commit. Compensation is a later cancel, payment failure, or expiration, which restores stock and does not rebuild the cart. A failure before commit rolls stock, order, and cart deletion back together. After commit, stock is held until create-intent or expiration.

```mermaid
sequenceDiagram
    participant C as Client
    participant O as OrderServiceImpl
    participant DB as MySQL
    C->>O: POST /api/orders/checkout
    O->>DB: SELECT books FOR UPDATE in id order
    O->>DB: insert order, items, decrement stock, delete cart items
    O-->>C: 201 PENDING_PAYMENT
```

## Workflow G — Payment

Create intent requires an idempotency key. The same key returns the existing payment. A `PAYMENT_FAILED` order is reopened, which locks books and decrements stock again, then set to `PENDING_PAYMENT`. An active `INITIATED` or `REQUIRES_ACTION` payment is returned and the new key is ignored. Otherwise a payment row is inserted and `provider.createIntent` runs before commit. A Paystack error that throws rolls the insert back. A timeout after Paystack accepted the charge and before commit leaves a provider charge with no local row. `PaymentVerificationRetryPolicy` is not used.

Webhook is public. The provider verifies the signature. Unknown events are ignored. The payment is loaded by reference. A terminal payment is returned unchanged. A success command must also pass `confirmPayment` before `applySuccess`. Failure marks the payment failed, restores stock, and sets `PAYMENT_FAILED`.

Verify is owner-only. A non-terminal payment calls `confirmPayment` and then the success path. A negative confirm is 409 and does not change status.

Refund calls the provider inside the transaction, then sets `REFUNDED` and cancels the order, which restores stock. Provider success followed by a local rollback is an inconsistent refund.

```mermaid
sequenceDiagram
    participant C as Client
    participant P as PaymentServiceImpl
    participant Pay as PaymentProvider
    participant O as OrderService
    C->>P: POST /intent
    P->>Pay: createIntent inside the transaction
    P-->>C: authorization URL
    Pay->>P: POST /webhook/{provider}
    P->>Pay: confirmPayment
    P->>O: markPaid
```

## Workflow H — Order lifecycle

Checkout creates `PENDING_PAYMENT`. `PENDING` is in the enum and the admin map and is not what checkout writes. Stock leaves at checkout and at reopen. Stock returns on payment failure, unpaid expiry, admin cancel, and refund cancel. `markPaid` does not change stock. Shipping and delivery do not change stock.

```mermaid
stateDiagram-v2
    [*] --> PENDING_PAYMENT: checkout
    PENDING_PAYMENT --> CONFIRMED: markPaid
    PENDING_PAYMENT --> PAYMENT_FAILED: webhook or confirm failure
    PENDING_PAYMENT --> CANCELLED: admin or expiration
    PAYMENT_FAILED --> PENDING_PAYMENT: reopenForPayment
    PAYMENT_FAILED --> CANCELLED: admin
    CONFIRMED --> SHIPPED: admin
    CONFIRMED --> CANCELLED: admin or refund
    SHIPPED --> DELIVERED: admin
    SHIPPED --> CANCELLED: admin
```

## Workflow I — Notifications

Only `UserRegisteredEvent` is published. The listener is `@Async("notificationExecutor")` and `@TransactionalEventListener(AFTER_COMMIT)`. The policy name is `notification-creation`. The attempt transaction is `REQUIRES_NEW`. Inbox reads use the principal's user id. `PUT /{notificationId}/read` calls `markAsRead(userId, notificationId)`. `PATCH /{id}/read` calls `markAsRead(id, userId)`, which is reversed (`NotificationController` lines 71–79 and 96–107).

```mermaid
sequenceDiagram
    participant U as UserService
    participant L as NotificationEventListener
    participant R as RetryExecutor
    participant W as WelcomeNotificationAttempt
    participant N as NotificationService
    U->>U: commit registration
    U-->>L: UserRegisteredEvent after commit
    L->>R: executeVoid
    R->>W: create
    W->>N: createNotification WELCOME
```

## Workflow J — Schedules

Refresh-token cleanup is hourly. Unpaid expiration uses a fixed delay, default 5 minutes, TTL default 45 minutes, batch 50. Executor gauges run every 5 seconds. Expiration does not call the provider. `cancelUnpaid` is idempotent once the order is `CANCELLED`. Two nodes can both observe `PENDING_PAYMENT` before either commits.

External calls inside transactions are Paystack create, confirm, and refund. There is no email and no broker.

Checkout plus payment is consistent only if payment completes or expiration releases stock. Money can be captured at Paystack after local expiration because the job does not void the provider payment. `markPaid` then rejects a `CANCELLED` order (`OrderServiceImpl` lines 176–181).

---

# 04 — Domain model and database

Schema source: Flyway `V1`–`V9` under `src/main/resources/db/migration`. Hibernate `ddl-auto=validate`. Timestamps on `BaseEntity` are `Instant`. JDBC timezone is UTC.

## Tables

| Table | Entity | PK | Notes |
|---|---|---|---|
| `user` | `User` | `id` | unique username, unique email, role string |
| `books` | `Book` | `id` | unique ISBN, indexes on category and author, stock integer, price double |
| `carts` | `Cart` | `id` | FK user `ON DELETE CASCADE`. Index on user id. No unique user id in `V4` |
| `cart_items` | `CartItem` | `id` | FKs cart and book cascade. No unique `(cart_id, book_id)` in `V4` |
| `orders` | `Order` | `id` | FK user restrict. Indexes user id and status. Money is `DOUBLE` |
| `order_items` | `OrderItem` | `id` | FK order cascade, book restrict. Snapshot price |
| `payments` | `Payment` | `id` | unique idempotency key. FK order restrict. `V8` adds authorization URL |
| `refresh_tokens` | `RefreshToken` | `id` | unique token. FK user cascade |
| `login_attempts` | `LoginAttempt` | `id` | unique username |
| `notifications` | `Notification` | `id` | FK user. Index recipient id. No unique business key (`V9`) |

`V6` fixes the order status column type. `V7` widens the status enum for payment states.

## Relationships

```mermaid
erDiagram
    USER ||--o| CART : owns
    USER ||--o{ ORDER : places
    USER ||--o{ REFRESH_TOKEN : has
    USER ||--o{ NOTIFICATION : receives
    CART ||--o{ CART_ITEM : contains
    BOOK ||--o{ CART_ITEM : referenced
    ORDER ||--|{ ORDER_ITEM : contains
    BOOK ||--o{ ORDER_ITEM : snapshotted
    ORDER ||--o{ PAYMENT : paid_by
    USER ||--o| LOGIN_ATTEMPT : keyed_by_username
```

Login attempts are not a foreign key to `user`. They key on the username string, so a lock row can exist for a name that is not a user.

Cardinality of cart to user is intended to be one cart. The migration does not declare `UNIQUE(user_id)`. `getOrCreateCart` can insert a second cart if two requests race.

`cart_items` has no unique `(cart_id, book_id)`. `addItem` checks then inserts. Two concurrent adds can create two rows for the same book.

## Fetching

User on order, cart, and payment is `LAZY`. Cart and order item queries that need books use explicit `JOIN FETCH` (`findByCartIdWithBooks`, `findByOrderIdWithBooks`). `open-in-view` is false, so a lazy touch outside a transaction fails. `UserService.refresh` documents that and reads the user from the rotated token loaded inside the transaction.

## Locking

`BookRepository.findByIdForUpdate` and `LoginAttemptRepository` use `PESSIMISTIC_WRITE`. No `@Version` optimistic lock was found. Lost updates are possible on book catalogue `update`, which sets stock without the write lock, and on notification `markAsRead`, which uses dirty checking without a row lock.

## Invariants enforced in the database

- Unique user username and email, book ISBN, payment idempotency key, refresh token value, login-attempt username.
- FKs as listed. Order and payment deletes are restricted by user or order. Deleting a user fails if orders, payments, or notifications remain. Carts, cart items, and refresh tokens cascade.

Not enforced: one cart per user, one cart row per book, one notification per recipient/type/reference, non-negative stock, order total equals sum of lines.

## Money and time

Prices and totals are `Double` / SQL double. That is a correctness risk for currency. Notification and entity timestamps are `Instant`. Payment currency defaults to `GHS` in dev and prod properties. The entity field default string is `USD` (`Payment` line 44) and is overwritten by `payment.currency` when the service constructs the row.

## Lifecycle

- User: insert at register. No delete API.
- Cart: insert at register. Items replaced during shopping and deleted at checkout. Cart row remains.
- Order: insert at checkout as `PENDING_PAYMENT`. Terminal `CANCELLED` or `DELIVERED` (delivered has no further transition).
- Payment: insert at intent as `INITIATED`, then `REQUIRES_ACTION`. Terminal `SUCCEEDED`, `FAILED`, `CANCELLED`, `REFUNDED`.
- Notification: insert by `NotificationService.createNotification`. Read state is `readAt`.
- Refresh token: insert, mark used, or delete.
- Login attempt: upsert under lock.

```mermaid
stateDiagram-v2
    [*] --> INITIATED: createIntent insert
    INITIATED --> REQUIRES_ACTION: provider returns URL
    REQUIRES_ACTION --> SUCCEEDED: webhook or verify
    REQUIRES_ACTION --> FAILED: webhook failure
    SUCCEEDED --> REFUNDED: admin refund
    FAILED --> [*]
    CANCELLED --> [*]
    REFUNDED --> [*]
```

`CANCELLED` exists on the payment enum. This assessment did not find a service method that sets it. Expiration cancels the order, not the payment row. Uncertainty: a stale `REQUIRES_ACTION` payment can remain after the order is `CANCELLED`.

## N+1 and performance

List endpoints map orders with `toOrderResponse`, which queries items per order (`OrderServiceImpl` lines 274–276). An order page is one query plus one item query per order. Book search uses `LIKE '%term%'` on title, author, and ISBN, which will not use a normal btree index for the leading wildcard. Checkout holds write locks on every book in the cart until commit, including the time spent inserting rows. It does not call the network. Payment create does.

## Ownership matrix

| Table | Writer | Reader |
|---|---|---|
| user, carts | `UserService.register` | auth, cart |
| cart_items | `CartServiceImpl`, checkout delete | cart, checkout |
| books | `BookServiceImpl`, checkout, restore | catalogue, cart, checkout |
| orders, order_items | `OrderServiceImpl` | orders, payments |
| payments | `PaymentServiceImpl` | payments, admin |
| refresh_tokens | `RefreshTokenServiceImpl` | login, refresh, logout |
| login_attempts | `AccountLockServiceImp` | login |
| notifications | `NotificationService` | notification API |

---

# 05 — Transactions and consistency

Default propagation is `REQUIRED`. Isolation is the MySQL default, typically `REPEATABLE READ`, and is not overridden in annotations. Read-only is set on query methods. The only `REQUIRES_NEW` is `WelcomeNotificationAttempt.create`. `AccountLockServiceImp.registeredFailure` sets `noRollbackFor` for `InvalidCredentialsException` and `AccountLockedException`.

`UserService` imports `jakarta.transaction.Transactional`. Every other transactional service inspected uses Spring's annotation.

## Boundary matrix

| Operation | Owner | DB changes | Commit | External call inside TX | Rollback | Consistency note |
|---|---|---|---|---|---|---|
| Register | `UserService.register` | user, cart, event | method return | none | duplicates and cart failure undo the user | notification is after commit |
| Login | none on `login` | lock row, refresh row in nested TXs | each callee | none | password failure does not remove the failure increment | access token exists only in the response |
| Refresh | `UserService.refresh` plus token service | old token used, new token | method return | none | failure leaves the old token unused | theft path revokes all |
| Logout | `UserService.logout` | delete refresh; blacklist is Redis or Caffeine | DB commit does not cover the blacklist | blacklist write | blacklist and DB can diverge | |
| Cart mutations | `CartServiceImpl` | cart_items | method return | none | full rollback | no row lock, duplicate item race |
| Checkout | `OrderServiceImpl.checkout` | order, items, stock, delete cart items | method return | none | full rollback | stock held before payment exists |
| Create intent | `PaymentServiceImpl.createIntent` | payment, maybe stock via reopen | method return | `createIntent` HTTP | provider error rolls back the insert | timeout after provider success is uncertain |
| Webhook | `handleWebhook` | payment and order status, maybe stock | method return | `confirmPayment` HTTP | provider error rolls back local update | terminal replay does not call the provider again |
| Verify | `verifyByReference` | same as success path | method return | `confirmPayment` | 409 leaves status unchanged | |
| Refund | `refund` | payment REFUNDED, order CANCELLED, stock | method return | `refund` HTTP | local rollback after provider success is inconsistent | |
| Expire | `expireStalePendingOrders` | per order cancel and stock | one transaction for the batch | none | one order's exception is caught and skipped | long transaction around the batch |
| Welcome notification | `WelcomeNotificationAttempt` | one notification | attempt return | none | attempt rollback does not affect the user | |
| Book stock set | `updateStock` | books.stock | method return | none | | lock held |
| Book update | `update` | all book columns including stock | method return | none | | no pessimistic lock |
| Mark notification read | `NotificationService.markAsRead` | readAt | method return | none | | no row lock |

`expireStalePendingOrders` is `@Transactional` and calls `expireOne` in a loop inside that transaction. A skipped exception does not mark the outer transaction rollback-only only if the exception is caught before it leaves the proxy. The catch is inside the same class, so it is not a new transaction. Caught exceptions do not mark rollback-only. A runtime exception from `cancelUnpaid` that is caught is still the same transaction. If `cancelUnpaid` participates in the outer transaction and throws, the catch swallows it. If that inner call set rollback-only before throwing, the outer commit will fail. `cancelUnpaid` throws `BookstoreException` for a bad status before stock changes. For a normal race to `CANCELLED`, it returns. Uncertainty remains if a lock timeout inside `restoreStock` marks the batch rollback-only. That would stop the whole page. This should be confirmed with a test. It is not proven here.

## Self-invocation

`PaymentServiceImpl.expireOne` and `OrderServiceImpl.restoreStock` are private or same-class calls. They join the caller's transaction. They do not start a new one. That is correct for checkout. It means expiration is one transaction for up to `expiration-batch-size` orders (default 50), each taking book locks.

`reopenForPayment` is called through the injected `OrderService` proxy from `createIntent`, so it joins `createIntent`'s transaction rather than committing early. Stock re-reservation and the payment insert commit together. Good. The provider HTTP call is still inside that same transaction.

## Registration versus notification

Registration commits user and cart, then the listener runs. `WelcomeNotificationAttempt` uses `REQUIRES_NEW`, so a lock failure rolls back only that attempt. `NotificationRetryIntegrationTest` covers success, retry, exhaustion, permanent failure, attempt rollback, registration rollback, and the async executor. Those tests passed on 2026-12-17.

## Checkout versus payment

Checkout commits stock reduction and an empty payment relationship. Create-intent is a later transaction. Nothing ties them with a saga. Compensation is expiration or payment failure. Expiration does not void the provider charge because the charge may not exist yet, or may exist if the customer paid and the webhook was lost. Lost webhook plus expiration can cancel an order after the customer paid. Verify can still mark a non-terminal payment succeeded, but expiration does not look at payments first. If expiration has already set `CANCELLED`, `markPaid` rejects anything other than `PENDING_PAYMENT` (`OrderServiceImpl` lines 176–181). A paid-then-expired order cannot be confirmed by the current `markPaid`. That is an inconsistent-state path.

## Idempotency

| Operation | Idempotent? |
|---|---|
| Register | no, second call is 409 |
| Checkout | no, second call sees an empty cart |
| Create intent same key | yes, returns existing |
| Create intent new key while one is active | returns the active payment and ignores the new key |
| Webhook terminal | yes |
| markPaid when CONFIRMED | yes |
| Refund when REFUNDED | yes |
| Welcome notification | no unique key, reference id is null, duplicate check is skipped |
| Cart add | not under concurrency |

## Connection hold

Paystack create, confirm, and refund run before commit. Pool settings in prod: max 20, connection timeout 30s (`application-prod.properties` lines 14–16). A slow provider occupies a connection from the pool. Checkout does not.

Proposed: move provider calls outside the transaction, persist an intent first, and reconcile. This is a proposal, not the current design.

---

# 06 — Security and identity

## What is implemented

Stateless session (`SessionCreationPolicy.STATELESS`). CSRF disabled because the API does not use cookies for authentication. CORS allows configured origins, methods, and headers `Authorization`, `Content-Type`, `Accept`, `Idempotency-Key`, `X-Paystack-Signature`, `X-Webhook-Secret`. Credentials are allowed.

Filter order: `RateLimitFilter` at highest precedence when enabled, then `JwtFilter` before `UsernamePasswordAuthenticationFilter`.

`JwtFilter` skips when the header is absent (the request continues and authorization decides). A present Bearer token is parsed, rejected if the `jti` is blacklisted, and turned into `UserPrincipal`.

Passwords: BCrypt strength from `security.password-encoder.strength` default 12. The encoder bean is the one `DaoAuthenticationProvider` uses.

Roles: `ROLE_USER` and `ROLE_ADMIN` on `User.Role`. Method security is enabled. The matchers in `SecurityConfig` lines 88–109 are the enforcement point. No `@PreAuthorize` inventory was required for the controllers inspected; admin paths use the request matcher.

## Token lifecycle

```mermaid
stateDiagram-v2
    [*] --> Issued: login or refresh
    Issued --> Blacklisted: logout of this access token
    Issued --> Expired: exp claim
    Blacklisted --> Rejected: JwtFilter
    Expired --> Rejected: parser
```

Refresh tokens are random rows, not JWTs. Rotation invalidates the previous row by marking it used. Presenting a used token revokes all refresh tokens for the user. Access tokens already issued to other devices are not blacklisted on logout-all.

Blacklist store: `CaffeineTokenBlacklist` when the profile is not `prod`. `RedisTokenBlacklist` when the profile is `prod` (`TokenBlacklistConfig`). TTL is the remaining access-token life. Redis down in production means logout cannot revoke, or login/logout fails when the blacklist is written. Dev disables Redis health (`application-dev.properties`). Prod does not set `management.health.redis.enabled=false`, and `spring.data.redis.host` defaults to localhost for every profile (`application.properties` lines 46–47).

## Protected endpoints

| Matcher | Rule |
|---|---|
| POST `/api/auth/register`, `/login`, `/refresh` | public |
| GET `/api/books/**` | public |
| GET `/actuator/health`, `/actuator/info` | public |
| GET `/actuator/prometheus` | public if `security.actuator.prometheus-public=true`, else `ADMIN` |
| Swagger paths | public if `security.swagger-public=true` |
| POST `/api/payments/webhook/**` | public |
| `/api/admin/**` | `ADMIN` |
| everything else | authenticated |

Logout requires authentication, so a caller must still possess a token that passes `JwtFilter`.

## Webhook trust

The webhook is public. Trust is the provider's signature check inside `parseAndVerifyWebhook`. A missing or wrong signature must fail inside the provider. This assessment did not re-read every branch of `PaystackPaymentProvider`. The service refuses a provider name that does not match the payment row (lines 147–152). Replay of a terminal payment does not change state.

## Secrets

Names only: `JWT_SECRET`, `DB_PASSWORD`, `DB_USERNAME`, `PAYSTACK_SECRET_KEY`, `PAYSTACK_PUBLIC_KEY`, `PAYMENT_WEBHOOK_SECRET`. Dev reads `JWT_SECRET` and Paystack keys from the environment. Optional `.env` import is in `application.properties` line 2. `.env` must not be committed. `global-bundle.pem` is in the tree and was not opened.

Prod requires `JWT_SECRET` with no default. Dev has no default either. A boot without the profile that defines `jwt.secret` fails placeholder resolution.

Docker Compose interpolates `JWT_SECRET` and Paystack keys from the host environment. The MySQL service has a local default password in the compose file. That default is a local-only risk. It is not repeated here.

## Resource ownership

Orders: `findByIdAndUser_Id`. Payments verify: compare `payment.order.user.id` to the caller. Notifications: repository methods take the principal's user id. Cart: cart is loaded by user id. Admin endpoints do not check ownership because the role is global.

The PATCH notification handler passes the path id as the recipient id. That is an authorization bug as well as a routing bug: `markAsRead` looks up the notification by the wrong identifier and returns not found rather than another user's row. It fails closed. It does not leak another user's notification. It also does not mark the intended row.

## Gaps found by reading code

- No password reset, email verification, or MFA.
- No admin user-management API.
- Logout-all does not revoke other access tokens.
- Rate limit is per process and per IP. It is not on the JWT subject. A shared NAT shares one bucket.
- Webhook is unauthenticated at the Spring layer. Signature quality depends on the provider adapter.
- CORS allow-credentials with JWT in the Authorization header is unnecessary. It is not by itself a token leak.
- Swagger and Prometheus are public in the default and dev settings.
- No audit log of admin refunds beyond application logs and a Micrometer counter.
- Account lock is per username, not per IP. Rate limit is per IP, not per username. They do not share a model.

## Identity readiness (not implemented)

| Future capability | Current base | Gap |
|---|---|---|
| Auth0 / OIDC / OAuth PKCE | local username and BCrypt | no issuer, no authorization-code client, no external `sub` |
| MFA | none | no second factor store |
| Federated identity and account linking | none | `user` has no external subject column |
| Provisioning | register assigns `ROLE_USER` only | no SCIM, no admin invite |
| Centralized authorization | role on the user row and URL matchers | no policy engine |
| WebSocket auth | no WebSocket endpoint | would need a handshake that checks the same JWT and ownership |

These are absences, not partial integrations. Adding Auth0 is a new workstream. It should not be folded into the notification MVP.

```mermaid
flowchart LR
    Client --> RateLimit
    RateLimit --> JwtFilter
    JwtFilter --> Blacklist
    JwtFilter --> SecurityChain
    SecurityChain --> Controllers
    Controllers --> OwnershipChecks
```

---

# 07 — API inventory

Eight controllers. Thirty-five mappings. Success codes are the `ResponseEntity` status in the controller unless the method returns a bare object, in which case Spring uses 200. Error bodies come from `GlobalSecurityExceptionHandler` or the security entry point. This catalogue does not restate every validation annotation. Request DTOs use Bean Validation where the controller parameter is `@Valid`.

Versioning is inconsistent: only notifications use `/api/v1`.

## Identity — `AuthController` `/api/auth`

| Method | Path | Auth | Request | Success | Service |
|---|---|---|---|---|---|
| POST | `/register` | public | `RegisterRequest` | 201 text | `UserService.register` |
| POST | `/login` | public | `LoginRequest` | 200 `JwtResponse` | `login` |
| POST | `/refresh` | public | refresh body | 200 `JwtResponse` | `refresh` |
| POST | `/logout` | authenticated | access and refresh | 204 | `logout` |
| POST | `/logout-all` | authenticated | access token, principal name | 204 | `logoutAll` |

Register and login are not idempotent. Refresh rotates state and is not safe to retry with the same refresh token after success. Logout is safe to retry only until the access token is blacklisted; a second call with the same access token is 401.

## Catalogue — `BookController`

| Method | Path | Auth | Success | Service |
|---|---|---|---|---|
| GET | `/api/books` | public | 200 page | `findAll` |
| GET | `/api/books/{id}` | public | 200 `BookResponse` | `findById` |
| GET | `/api/books/isbn/{isbn}` | public | 200 | `findByIsbn` |
| POST | `/api/admin/books` | ADMIN | 201 | `create` |
| PUT | `/api/admin/books/{id}` | ADMIN | 200 | `update` |
| PATCH | `/api/admin/books/{id}/stock` | ADMIN | 200 | `updateStock` |
| DELETE | `/api/admin/books/{id}` | ADMIN | 204 | `delete` |

Query parameters for list: `category`, `author`, `search`, plus pageable. Create conflicts on ISBN.

## Cart — `CartController` `/api/cart` authenticated

| Method | Path | Success | Service |
|---|---|---|---|
| GET | `/api/cart` | 200 `CartResponse` | `getCart` |
| POST | `/api/cart/items` | 201 | `addItem` |
| PATCH | `/api/cart/items/{bookId}` | 200 | `updateItemQuantity` |
| DELETE | `/api/cart/items/{bookId}` | 200 | `removeItem` |
| DELETE | `/api/cart` | 200 | `clearCart` |

Add is not idempotent. Repeating it increases quantity.

## Orders

| Method | Path | Auth | Success | Service |
|---|---|---|---|---|
| POST | `/api/orders/checkout` | user | 201 `OrderResponse` | `checkout` |
| GET | `/api/orders` | user | 200 page | `findByUser` |
| GET | `/api/orders/{id}` | user | 200 | `findById` |
| GET | `/api/admin/orders` | ADMIN | 200 page | `findAll` |
| PATCH | `/api/admin/orders/{id}/status` | ADMIN | 200 | `updateStatus` |

Checkout is not idempotent.

## Payments

| Method | Path | Auth | Success | Service |
|---|---|---|---|---|
| POST | `/api/payments/intent` | user | 200 `PaymentIntentResponse` | `createIntent` |
| POST | `/api/payments/webhook/{provider}` | public | 200 or empty | `handleWebhook` |
| GET | `/api/payments/order/{orderId}` | user | 200 | `findByOrder` |
| GET | `/api/payments/verify/{reference}` | user | 200 | `verifyByReference` |
| GET | `/api/admin/payments` | ADMIN | 200 page | `findAllAdmin` |
| GET | `/api/admin/payments/{id}` | ADMIN | 200 | `findByIdAdmin` |
| POST | `/api/admin/payments/{id}/refund` | ADMIN | 200 | `refund` |

Intent requires header `Idempotency-Key`. Same key is idempotent. Verify is safe once `SUCCEEDED`. Verify before the provider has captured returns 409.

## Notifications — `NotificationController` `/api/v1/notifications` authenticated

| Method | Path | Success | Service call |
|---|---|---|---|
| GET | `/api/v1/notifications` | 200 page | `getNotifications(userId, pageable)` |
| GET | `/unread` | 200 page | `getUnreadNotifications` |
| GET | `/unread-count` | 200 integer | `getUnreadCount` |
| PUT | `/{notificationId}/read` | 200 | `markAsRead(userId, notificationId)` |
| PATCH | `/{id}/read` | intended 200 | `markAsRead(id, userId)` **argument order is reversed** |
| PATCH | `/read-all` | 200 count | `markAllAsRead(userId)` |

Two routes mark one notification as read. PUT matches the service signature `markAsRead(Long recipientId, Long notificationId)`. PATCH does not.

## Inconsistencies

- Prefix `/api` versus `/api/v1`.
- Register returns plain text. Other writes return JSON.
- 201 versus 200 is not uniform (register, book create, cart add, and checkout return 201; payment intent and cart updates return 200; logout returns 204).
- Error JSON from the security entry point uses `status`, `error`, `message`, `path`. Domain errors use `ErrorCode` through the handler. Clients see two shapes.
- Pagination is Spring page/size on some lists and a raw integer for unread count and mark-all.
- Idempotency exists for payments only.

---

# 08 — External integrations

| System | Status | Protocol | Auth | Used for | If unavailable |
|---|---|---|---|---|---|
| MySQL 8 | Implemented | JDBC | `DB_USERNAME`, `DB_PASSWORD` | all durable state, Flyway | application cannot serve writes or consistent reads |
| Redis | Partial | Redis protocol, Lettuce | no password in the reviewed properties | prod access-token blacklist only | prod logout/blacklist fails; dev uses Caffeine and does not need Redis for correctness. Health may still be DOWN if the actuator check is on |
| Paystack | Implemented when `payment.provider=paystack` | HTTPS REST | `PAYSTACK_SECRET_KEY` | intent, verify, webhook, refund | checkout still works; payment intent fails |
| Mock payments | Implemented when provider is `mock` | in process | none | local and tests | n/a |
| Prometheus | Optional Compose | HTTP scrape | none in dev | metrics | no operational loss of the API |
| Grafana | Optional Compose | HTTP | admin user env | dashboard | none for the API |
| SMTP / email | Missing | — | — | — | welcome text is stored in MySQL, not emailed |
| Broker | Missing | — | — | — | events are in-process only |
| OIDC provider | Missing | — | — | — | — |
| Spring Cloud Config | Unused project | HTTP | — | not called | bookstore boots from local files |
| Eureka | Unused project | HTTP | — | not called | single process does not look up peers |
| AWS RDS, ElastiCache, ECS, ALB | Terraform only | — | variables in `infra/` | not invoked by Java | deploy job disabled |

## Paystack

`PaystackPaymentProvider` builds JSON including the customer email and posts to Paystack. Refunds post to the refund path. Timeouts are whatever Spring's `RestClient` or `RestTemplate` default is in that class. This assessment did not find a Resilience4j timeout or retry around those calls. `PaymentVerificationRetryPolicy` is not wired to `confirmPayment`.

Webhook authentication is a signature header, not a user JWT. The HTTP route is `permitAll`.

Idempotency: local unique key. Whether Paystack receives that key as its idempotency header depends on the provider request builder. The local database will not insert two payments with the same key.

## Redis versus Caffeine

| Concern | Store |
|---|---|
| Access-token blacklist in `prod` | Redis |
| Access-token blacklist otherwise | Caffeine, JVM local |
| Rate limit, all profiles | Caffeine `ProxyManager` in `RateLimitConfig` |
| HTTP session | none |
| Book or cart cache | none |
| Login lock | MySQL `login_attempts` |

`spring-boot-starter-data-redis` starts a Redis health indicator unless disabled. Dev disables it. Prod does not. A prod task without `REDIS_HOST` uses localhost and can report health DOWN or fail blacklist operations.

## Connection behavior

Prod Hikari: max pool `${HIKARI_MAXIMUM_POOL_SIZE:20}`, connection timeout 30000 ms, idle 600000, max lifetime 1800000. Datasource URL sets `useSSL=true` and `requireSSL=true`. Dev URL does not require SSL.

No HTTP client timeouts were confirmed in `PaystackPaymentProvider` during this pass. Treat provider timeouts as **not evidenced** rather than as configured.

## Configured and unused

- Resilience policies `payment-verification` and `inventory-read`.
- `RetryConfig` bean `notiifcationRetry`.
- Config server, discovery server, `config-repo`.
- Payment status `CANCELLED` (enum value, no writer found).
- Order status `PENDING` (enum and admin map, checkout does not set it).

---

# 09 — Application-wide resilience boundary matrix

Labels: **current** is what the code does. **Proposal** is not implemented. Do not add retries just because a call can fail.

Classifier and policies:

- `ExceptionClassifier` maps timeout, connection, HTTP 5xx, HTTP 4xx, `IllegalArgumentException`, and Spring DAO exceptions. Null input throws `NullPointerException`. Cause walk uses an identity set, so cycles stop. `IllegalArgumentException` returns `PERMANENT` without reading the cause.
- `NotificationRetryPolicy`: retry only when type is `TRANSIENT` and the outermost throwable is `CannotAcquireLockException`. Max 3, wait 2s. Wired.
- `PaymentVerificationRetryPolicy`: retry `TIMEOUT`, `CONNECTION_ERROR`, and HTTP 429. Not HTTP 5xx. Max 4, wait 3s. **Not called.**
- `InventoryRetryPolicy`: retry `TRANSIENT`, `TIMEOUT`, `CONNECTION_ERROR`. Max 3, wait 1s. **Not called.**
- `RetryExecutor` looks up the registry and runs Resilience4j. Unknown policy name throws `IllegalArgumentException` and does not run the supplier.

## Registration and identity

| Operation | Dependency | Failure | Criticality proposal | Customer impact | Current protection | TX | Idempotent | Retry now | Limits | Timeout | Fallback | Durable recovery | Reconcile | Compensate | Manual | Escalate when | Proposal |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Register | MySQL | duplicate or disk | P1 | cannot join | unique keys, one TX with cart | user+cart | no | no | — | pool | 409 | user row is the record | no | delete user if a bad account must be removed | yes | repeated 500s | keep synchronous; do not retry unique violations |
| Welcome notification | MySQL | lock or permanent | P2 | account exists, no inbox row | after commit, 3 lock retries, REQUIRES_NEW | attempt only | no | yes, lock only | 3 incl. first | 2s fixed | none | no outbox | compare users without a WELCOME row | insert welcome | yes | retries exhausted | walk causes for wrapped lock; store failed user ids |
| Login | MySQL, BCrypt | bad password, lock, DB down | P1 | cannot sign in | lockout, no retry | split | no | no | 5 failures | — | 401 / 423 | lock row | no | unlock after duration | yes | lockout storm | do not retry passwords |
| Refresh rotation | MySQL | stolen token | P0 | session dies | reuse revokes all refresh tokens | rotation | no | no | — | — | 401 | token rows | no | user logs in again | if mass revoke | theft spike | do not retry a used token |
| Logout blacklist | Redis in prod, Caffeine otherwise | store down | P1 | token may stay valid | TTL on JWT still expires it | refresh delete separate from blacklist | mostly | no | — | — | access token expires in 15 min default | no | compare jti | wait for exp | yes if Redis is down in prod | blacklist error rate | fail logout visibly; do not pretend revoke succeeded |
| Book read | MySQL | DB down | P2 | cannot browse | none | read-only | yes | policy exists, unused | 3 / 1s | none set | 500 | catalogue is source | no | no | no | error budget | a short retry on read is safe; wire it only around the query |
| Book write | MySQL | lost stock update | P1 | wrong stock | ISBN unique; stock set uses a lock; full update does not | one TX | no | no | — | — | 409 ISBN | row | no | correct stock | yes | negative stock | stop concurrent catalogue updates from skipping the lock |
| Checkout stock | MySQL locks | deadlock, oversell | P0 | order fails or double sell | locks in book-id order | checkout TX | no | no | — | lock wait is DB default | 400 stock | order row | no | cancel restores | yes | deadlock rate | do not auto-retry checkout; the cart is cleared only on commit, so a client retry after a timeout can create a second order if the first committed |
| Cart write | MySQL | duplicate lines | P2 | wrong quantity | soft stock check | cart TX | no | no | — | — | 400 | lines | no | customer edits cart | rare | duplicate line reports | unique `(cart_id, book_id)` |
| Payment create | Paystack + MySQL | timeout after provider accept | P0 | possible charge, no local row | unique idempotency key | holds TX during HTTP | same key yes | no | — | not set in code | 502/500 | no outbox | ask Paystack by reference | refund if charged and no order | yes | any timeout | persist intent, call provider outside TX, then reconcile |
| Webhook | Paystack | bad signature, confirm false | P0 | paid customer stays unpaid | signature, second confirm, terminal replay | webhook TX includes confirm HTTP | terminal yes | no | — | not set | 400 | payment row | verify endpoint | expiration can cancel a paid order | yes | webhook 4xx/5xx | ack fast, process after durable insert; do not expire an order that has a successful provider charge |
| Verify | Paystack | not yet paid | P1 | customer retries | 409, no state change | TX includes HTTP | once succeeded, yes | policy unused | 4 / 3s would apply if wired | none | 409 | payment row | same as webhook | no | customer retries | repeated 5xx | wire the verification policy only around `confirmPayment`, and retry 5xx only if product agrees |
| Refund | Paystack | provider ok, DB rolls back | P0 | money returned, order still confirmed | none for that split | TX includes HTTP | already REFUNDED yes | no | — | none | 502 | no | list SUCCEEDED payments whose provider refund exists | cancel order if provider refund exists | yes | any refund 502 | call provider after a local REFUND_PENDING row |
| Unpaid expiry | MySQL | cancels a paid order | P0 | customer charged, order cancelled | status check only | batch TX | second cancel no-ops | no | batch 50 | job delay 5 min | none | order status | compare provider before cancel | restore is already done; may need to re-confirm | yes | paid and cancelled | provider lookup before cancel |
| Redis down | Redis | prod blacklist | P1 | logout weak or errors | dev Caffeine | — | — | no | — | Lettuce default | dev does not use Redis | JWT exp | no | — | yes | health DOWN | set prod `REDIS_HOST`; do not use Redis for rate limit until a distributed proxy exists |
| DB down | MySQL | all writes | P0 | store closed | Hikari, validate schema | — | — | no blanket retry | — | 30s prod connect | 500 | Flyway history | restore backup | — | yes | connection errors | multi-AZ is Terraform-only today |
| Scheduler double run | two JVMs | double expire | P2 | usually safe | cancel is idempotent | per design one TX | yes for cancel | no | — | — | — | — | — | — | no | stock oscillation | add a cluster lock before a second instance |

## Operations that must not be blindly retried

- Login and register (duplicate or lockout side effects).
- Checkout after a client timeout (the first commit may have emptied the cart and taken stock).
- Refresh (rotation consumes the token).
- Refund and provider create (uncertain external outcome).
- Webhook processing before the event is stored (retry belongs to the provider's redelivery, after a durable receipt).

## Operations where a limited retry is justified

- Welcome notification lock failures, already implemented, with the cause-chain gap.
- Book and inventory reads, policy present, not connected.
- `confirmPayment` when the failure is a timeout or connection drop and the local status is still `REQUIRES_ACTION`. The policy exists. The call site does not use it. HTTP 5xx is currently excluded. That exclusion is a product decision, not an accident to "fix" silently.

## Customer wait

Registration, login, cart, checkout, and verify are synchronous. The customer waits. Notification delivery does not block the register response. Payment authorization waits on Paystack inside the request. There is no deferred payment worker.

## When to stop and page a person

Proposal, not a live alert: stop automatic notification retries at 3. Stop payment retries at the configured 4 once wired. Open an incident when refund or intent returns an ambiguous timeout, when a webhook signature failure spikes, or when unpaid expiration cancels an order whose provider capture succeeded. Evidence to keep: order id, payment idempotency key, provider payment id, HTTP status, and whether stock was restored. Owner proposal: payments for charge ambiguity, catalogue for stock, identity for blacklist and lockout.

---

# 10 — Asynchronous and event-driven architecture

## Event catalogue

| Event | Producer | Payload | Consumer | Thread | Transaction |
|---|---|---|---|---|---|
| `UserRegisteredEvent` | `UserService.register` line 76 | `userId` only | `NotificationEventListener.handleNotificationEvent` | `notificationExecutor-*` after commit | listener is not transactional; attempt is `REQUIRES_NEW` |

No other `publishEvent` call was found. No payment, order, or stock events.

Delivery is in-process Spring events. It is not durable. A crash after commit and before the listener runs drops the welcome notification. A rollback drops the event because the phase is `AFTER_COMMIT`. `NotificationRetryIntegrationTest` covers that rollback case.

Duplicate processing: the listener has no idempotency key. A repeated event would insert another welcome row because `referenceId` is null and the duplicate lookup is skipped. Normal registration publishes once.

## Executor

`AsyncConfig.notificationExecutor`: core 5, max 20, queue 100, keep-alive 60s, `CallerRunsPolicy`, wait for tasks on shutdown, 30s termination.

`CallerRunsPolicy` runs the task on the calling thread when the pool and queue are full. For `@Async`, the caller of the rejected task is the thread that submitted it. After commit, that submitter is the thread finishing the registration transaction, which is the HTTP request thread. Under saturation, welcome creation runs on the HTTP thread after the transaction has committed. It does not hold the registration transaction. It does hold the HTTP response until the attempt and its retries finish. With a 2s wait and 3 attempts, a saturated pool can add several seconds to `POST /register`.

Shutdown: queued tasks run, then the pool waits up to 30 seconds. Tasks still running after that are dropped. Those welcome notifications are lost.

There is no custom `AsyncUncaughtExceptionHandler` in production. Exhausted retries are logged by Spring's default handler and then discarded.

`NotificationExecutorMonitor` records pool metrics every 5 seconds.

```mermaid
flowchart TD
    HTTP[HTTP thread] --> TX[register TX commit]
    TX --> Submit[submit listener]
    Submit --> Pool{pool and queue full?}
    Pool -->|no| Workers[notificationExecutor]
    Pool -->|yes CallerRunsPolicy| HTTP
    Workers --> Retry[RetryExecutor 3 x 2s]
    HTTP --> Retry
    Retry --> DB[(notifications)]
```

## Schedulers

`@EnableScheduling` is declared twice. The three jobs share the default single-thread scheduler unless a `TaskScheduler` bean overrides it. A slow expiration batch can delay refresh-token cleanup and the metrics tick. That coupling is a limitation.

## Readiness for later mechanisms

| Mechanism | Ready? |
|---|---|
| Exponential backoff and jitter | no, waits are fixed `Duration` in properties |
| Non-blocking retry scheduling | no, Resilience4j retry sleeps the worker |
| Persistent failed-event recovery | no |
| Transactional outbox | no table, no relay |
| RabbitMQ | no dependency, no listener |
| Dead letter | no |
| Idempotent consumers | welcome consumer is not idempotent |
| Reconciliation of missing welcomes | possible by SQL, not implemented |
| Manual replay | no admin endpoint |

```mermaid
sequenceDiagram
    participant Reg as Registration TX
    participant Bus as Spring events
    participant Pool as notificationExecutor
    participant Try as RetryExecutor
    Reg->>Bus: publish before commit
    Note over Bus: held until AFTER_COMMIT
    Bus->>Pool: dispatch or CallerRuns
    Pool->>Try: notification-creation
    Try-->>Pool: success or last exception
```

---

# 11 — Monitoring and ITSM

## Present

- Actuator: health, info, and prometheus in the default exposure list. Prod exposes health and prometheus. Dev exposes all endpoints and always shows health details.
- HTTP latency histograms enabled (`management.metrics.distribution.percentiles-histogram.http.server.requests=true`).
- `BookstoreMetrics`: `bookstore.orders.checkout`, `bookstore.payments.intent.created`, `bookstore.payments.webhook`, `bookstore.orders.expired.unpaid`, `bookstore.payments.refund`.
- `NotificationExecutorMonitor`: executor gauges on a 5 second schedule.
- Prometheus scrape file `monitoring/prometheus.yml`. Grafana provisioning and a bookstore dashboard JSON.
- Logs: SLF4J on services. Login logs username length, not the full username, in some messages. Registration logs the username. No MDC correlation id was found. No OpenTelemetry or Brave dependency in `pom.xml`.

## Not present

Alertmanager rules, PagerDuty or Opsgenie config, ServiceNow, Jira Service Management, Zammad, incident deduplication, admin replay, audit table, runbooks tied to alerts. `docs/aws-restore-runbook.md` and `docs/monitoring.md` exist and were not re-verified line by line against Terraform. Treat them as prior documents, not as live alerts.

Redis health is disabled in dev only. Prod can show DOWN when Redis is absent even though the blacklist is the only Redis feature.

## Proposed metrics (not implemented)

| Domain | Signals |
|---|---|
| Identity | login success/failure, lockouts, refresh reuse, blacklist errors |
| Catalogue | search latency, zero-stock responses |
| Checkout | stock conflicts, lock wait, checkout rollback |
| Payments | intent timeout, webhook signature failure, verify 409, refund 502, paid-then-cancelled |
| Notifications | attempts, exhausted retries, queue depth, caller-runs count |
| Jobs | expired orders per run, cleanup deletions |

## Proposed escalation

These are not service commitments. No numeric SLO exists in the repository.

| Priority | Condition | Who | Human action |
|---|---|---|---|
| P0 | Provider timeout on intent or refund with unknown outcome | payments owner | look up the idempotency key at the provider before retrying |
| P0 | Webhook signature failures burst | payments owner | confirm the webhook secret and provider account |
| P1 | Redis blacklist errors in prod | identity owner | restore Redis; accept that existing access tokens live until exp |
| P1 | Notification executor queue near 100 or caller-runs | application owner | scale the pool or shed welcome work; do not block register |
| P2 | Unpaid expiration rate far above checkout rate | commerce owner | check webhook delivery |
| P3 | Prometheus down | platform | API keeps serving |

Readiness: Alertmanager, ServiceNow, Jira SM, and Zammad are not integrated. A webhook from Alertmanager would be new work. Do not add an ITSM product before the payment ambiguity and notification loss paths are visible as metrics.

---

# 12 — Infrastructure and deployment

## Local

`docker-compose.yml` runs MySQL 8.0, Redis 7, the app image, Prometheus, and Grafana. App profile `dev`. App waits for MySQL and Redis health. App health is `wget` on `/actuator/health`. Ports: MySQL `${DB_PORT:-3306}`, Redis 6379, app `${SERVER_PORT:-8080}`, Prometheus 9090, Grafana host 3001. Volumes: `mysql_data`, `prometheus_data`, `grafana_data`. No Redis volume, so blacklist data in a prod-like compose would vanish on recreate. Dev does not use Redis for the blacklist.

A developer can also run `./mvnw spring-boot:run` with profile `dev` against a host MySQL. That path does not start Redis. Dev health ignores Redis.

`Dockerfile` builds the Boot jar. This assessment did not re-read every instruction. Compose `build: .` uses it.

## Profiles

| | dev | prod | test | it |
|---|---|---|---|---|
| DB | env, createDatabaseIfNotExist | required env, SSL | CI MySQL `bookstore_test` | Testcontainers |
| Flyway | on | on, no baseline | see test properties | on |
| JWT | required env | required env | test secret in CI | test properties |
| Swagger | public | off | — | — |
| Prometheus | public default | admin only | — | — |
| Redis health | off | not disabled | — | off in it properties |

## Terraform (`infra/envs/staging`)

Modules: network, data (RDS and Redis endpoints), ALB with optional HTTPS, ECS service using the data endpoints and a container image variable. Monitoring module exists. Backend block is commented local-state guidance, not a configured remote backend. CI sets `DEPLOY_TO_AWS: 'false'`. This is deployable source, not evidence of a running cluster. Multi-AZ, backup retention, and desired count are module variables. Read `infra/modules/data/main.tf` before claiming Multi-AZ is on; this assessment did not treat variable defaults as a live setting.

Secrets in Terraform are variables (`paystack_secret_key`, `ghcr_token`, DB master secret ARN). Values were not read. ECS is wired to `db_master_user_secret_arn`, which is Secrets Manager-shaped. Confirm the module before calling Secrets Manager implemented.

## CI

`.github/workflows/ci-cd.yml`: push to `main` and `develop`, PR to `main`. Job `build-and-test` runs `./mvnw clean verify` with MySQL and Redis service containers and `SPRING_PROFILES_ACTIVE=test`. Later jobs build an image and can deploy to ECS only when the deploy flag is true. The flag is false.

CI MySQL is the `test` profile database. Notification `it` tests start their own Testcontainers MySQL and need Docker. CI has Docker on GitHub-hosted runners, so Testcontainers can work there. That was not re-executed for this document.

## Gaps

- One app process in Compose. No second instance.
- No backup job in Compose. RDS backup is only whatever the Terraform module sets.
- No remote Terraform state.
- Redis is a single container without persistence.
- Certificate bundle `global-bundle.pem` is in the tree. Its purpose is likely RDS TLS. It was not opened and must not be copied into docs.
- Horizontal scaling would split Caffeine rate limits and the Caffeine blacklist. Prod blacklist is Redis, so logout can be shared. Rate limits cannot.
- WebSocket stickiness is irrelevant until a WebSocket endpoint exists. ALB sticky sessions are not configured in the portion of `main.tf` read.

## Single points of failure today

The one JVM, one MySQL, and, in production as designed, one Redis for revocation. Paystack is an external SPOF for taking payment. The catalogue still reads if Paystack is down.

---

# 13 — Testing and quality

No coverage percentage is stated. JaCoCo is not declared in the portion of `pom.xml` reviewed. Do not invent a percentage.

## Test types found

| Area | Classes | Kind |
|---|---|---|
| Security config | `SecurityConfigTest`, `SecurityConfigPrometheusLockedTest` | MockMvc rules |
| JWT | `JwtutilTest`, `JwtFilterTest` | unit / filter |
| Auth and users | `AuthControllerTest`, `UserServiceTest` | MockMvc and service with DB in the integration-style user tests |
| Lock and rate limit | `AccountLockServiceTest`, `RateLimitFilterTest` | service and filter |
| Refresh | `RefreshTokenServiceTest` | service with DB |
| Books, cart | `BookControllerTest`, `CartControllerTest` | MockMvc |
| Orders | `OrderControllerTest`, `AdminOrderControllerTest`, `UnpaidOrderExpirationTest` | MockMvc and expiration |
| Payments | `PaymentControllerTest`, `AdminPaymentControllerTest` | MockMvc with mocked or test provider |
| Errors | `GlobalSecurityExceptionHandlerTest` | MVC |
| Notifications | `NotificationTest`, `NotificationServiceTest`, controller/service/repository/concurrency/retry integration tests | unit and Testcontainers |
| Resilience | classifier, context, three policies, executor, `ResilienceConfigTest`, listener, welcome attempt | unit, no Spring for most |

Profile `test` uses the CI MySQL database name `bookstore_test`. Profile `it` uses Testcontainers and is not a rollback-only class-level transaction, so `AFTER_COMMIT` can run.

## Last executed full suite

Command: `./mvnw test` on 2026-12-17.

Result: **301 tests, 299 passed, 2 failed, 0 errors, 0 skipped.**

Failures, left failing on purpose:

- `NotificationControllerIntegrationTest.patchMarksThePathNotification`: expected 200, was 404.
- `NotificationConcurrencyIntegrationTest.concurrentCreatesPersistOneNotification`: expected 1 row, was 2.

A later `./mvnw -Dtest=ResilienceConfigTest test` ran **6 tests, 6 passed**, including rejection of a negative wait. That method was not in the 301 count.

Notification retry integration tests passed in `./mvnw -Dtest=NotificationRetryIntegrationTest test` (6 tests) before the full suite, and the full suite also reported `Welcome notification retry` as 6 passed.

`UnpaidOrderExpirationTest` was reported as 6 passed in that full suite (`Expire unpaid orders`).

## Untested or weakly tested invariants

- Two checkouts racing on the last copy of a book. The lock exists. A concurrency test was not found.
- Paystack HTTP timeouts and signature failure with the real adapter. Tests should stay on `MockPaymentProvider`.
- Provider success followed by local refund rollback.
- Paid order cancelled by expiration.
- Cart duplicate lines under concurrency.
- Second cart for one user under concurrency.
- `InventoryRetryPolicy` and `PaymentVerificationRetryPolicy` are unit-tested and not integration-tested with `PaymentServiceImpl` or `BookServiceImpl`, because those services do not call them.
- Config server and discovery server have only application-context smoke tests in their own projects. They are outside the root surefire run.
- No performance suite is wired into `pom.xml`. `docs/load-testing.md` may describe a manual procedure. It was not executed.
- No contract test against Paystack.

## CI

`./mvnw clean verify` with the `test` profile. Failures in the two notification tests will fail CI once this working tree is pushed. That is appropriate.

## Safe commands

```bash
./mvnw test
./mvnw -Dtest=NotificationRetryIntegrationTest test
./mvnw -Dtest=ResilienceConfigTest test
```

`it` tests need Docker. The `test` profile needs a local or CI MySQL. Do not point tests at a production database.

---

# 14 — Non-functional requirements

No SLI, SLO, RTO, RPO, error budget, retention period, or peak-concurrency target is defined in code or in a requirements file. Do not invent numbers. The rows below say what the system does and what is missing.

| Quality | What exists | Gap |
|---|---|---|
| Availability | one process, health check, Compose restart | no second instance, no multi-AZ proof |
| Reliability | transactions around checkout; payment confirm before mark paid; notification retry for one exception | provider calls inside transactions; lost events; expiration can fight a captured payment |
| Scalability | stateless JWT; prod blacklist in Redis | Caffeine rate limit; single scheduler; pessimistic locks on hot books |
| Performance | pagination; open-in-view off; book filters | leading-wildcard LIKE; order list N+1; DOUBLE money |
| Security | BCrypt, JWT, RBAC, webhook signature, lockout | no MFA, logout-all gap, public Swagger in dev, PATCH bug |
| Maintainability | packages and Flyway | two retry configs, two transaction annotations, docs drift |
| Modularity | service boundaries inside one schema | payment service calls order service in-process; extraction would need a saga |
| Observability | Actuator, five business counters, executor gauges | no traces, no correlation id, no alerts |
| Recoverability | Flyway, idempotency key, refresh cleanup | no tested backup restore in this assessment; runbook file exists |
| Auditability | logs and refund counter | no audit table for admin actions |
| Data integrity | unique keys and FKs | stock not a check constraint; cart and notification uniqueness missing |
| Privacy | passwords hashed; some logs avoid full usernames | registration still logs username; email stored in clear; no retention delete |
| Supportability | actuator health | no replay tool, no ITSM |
| Cost | one small Compose stack; ECS variables for cpu and memory | no cost model |

Definitions still required before production claims: SLI for checkout and payment success, SLO for API availability, RTO and RPO for MySQL, retention for refresh tokens and notifications, and a peak concurrent checkout assumption for lock and pool sizing. Hikari max 20 is a configuration default, not a capacity plan.

---

# 15 — Architectural decisions already in the code

Rationales marked **inferred** are not written down as ADRs in `docs/adr` unless a file there says so. `docs/adr` exists as a directory. This assessment did not treat those files as the implementation. The decisions below are visible in code.

## ADR-D01 — Single deployable

- Context: catalogue, cart, orders, payments, and identity ship together.
- Implementation: one `pom.xml`, one `BookstoreApplication`.
- Inferred rationale: transactional checkout across stock and orders is simpler in one database.
- Alternative: microservices per domain.
- Advantage: one commit for checkout. Disadvantage: one pool, one release, payment HTTP blocks that pool.
- Revisit when a domain must scale or fail independently and the team can operate a saga.

## ADR-D02 — Stock decremented at checkout, payment later

- Implementation: `OrderServiceImpl.checkout` then `PaymentServiceImpl.createIntent`.
- Inferred rationale: do not oversell while the customer is paying.
- Alternative: reserve with an expiry row, or decrement only on `markPaid`.
- Advantage: simple stock math. Disadvantage: abandoned checkouts hold stock for up to the intent TTL, and a captured payment can race expiration.
- Revisit before high catalogue contention or real Paystack volume.

## ADR-D03 — Pessimistic locks in book-id order

- Implementation: `findByIdForUpdate` after sorting ids.
- Advantage: avoids lock-order deadlocks between carts. Disadvantage: hot books serialize checkouts.
- Revisit if lock waits dominate. Optimistic version plus retry is the alternative. Do not add that retry without a test.

## ADR-D04 — JWT access token plus opaque refresh token

- Implementation: JJWT and `refresh_tokens`.
- Advantage: access tokens are stateless; refresh theft can revoke a family. Disadvantage: logout of other devices does not revoke their access tokens.
- Revisit if session revocation must be immediate for every device.

## ADR-D05 — Redis only for the production blacklist

- Implementation: profile split in `TokenBlacklistConfig`. Rate limit stays on Caffeine.
- Inferred rationale: local development without Redis.
- Disadvantage: docs and rate-limit behavior diverge; prod still configures a Redis host for all profiles via the shared property.
- Revisit when more than one prod instance runs.

## ADR-D06 — Payment idempotency key in MySQL

- Implementation: unique `idempotency_key`, reuse of active payments.
- Advantage: duplicate submits do not create two local charges. Disadvantage: the provider call is inside the same transaction, so the key does not cover a crash window after Paystack accepts.

## ADR-D07 — Provider port with mock and Paystack

- Implementation: `PaymentProvider` and `PaymentProviderRegistry`.
- Advantage: tests avoid the network. Disadvantage: mock success paths can hide timeout behavior.

## ADR-D08 — Welcome notification after commit

- Implementation: transactional event, async executor, `REQUIRES_NEW`, Resilience4j only for lock exceptions.
- Advantage: registration is not rolled back by notification failure. Disadvantage: at-most-once delivery, fixed sleep, caller-runs under saturation.
- Revisit when payment and order notifications are added. Those need idempotency keys. Welcome currently has a null reference id.

## ADR-D09 — Central classifier, narrow policies

- Implementation: `ExceptionClassifier` plus three policies. Only one policy is used.
- Advantage: one place to name failures. Disadvantage: unused policies look like protection that is not there.
- Revisit when wiring verification. Do not retry every `FailureType`.

## ADR-D10 — Flyway and validate

- Implementation: `ddl-auto=validate`, migrations `V1`–`V9`.
- Advantage: schema is reviewed. Disadvantage: Hibernate will not heal drift. `V9` intentionally has no unique notification key.

## ADR-D11 — No WebSocket yet

- Implementation: none. Clients poll `GET /api/v1/notifications`.
- Revisit only for the notification MVP in the roadmap. Polling is the current contract.

## ADR-D12 — CI tests, deploy disabled

- Implementation: `DEPLOY_TO_AWS` false, Terraform present.
- Revisit when secrets, state backend, and a staging gate exist. `docs/production-checklist.md` is the prior checklist, not proof the gate passed.

---

# 16 — Current-state diagrams

Only components found in the repository. Unused config server and Eureka are shown as unused, not as part of the running request path.

## C4 system context

```mermaid
flowchart TB
    Customer[Customer]
    Admin[Administrator]
    App[Online Bookstore API]
    Paystack[Paystack]
    Customer --> App
    Admin --> App
    App --> Paystack
```

## C4 container

```mermaid
flowchart LR
    Client[HTTP client]
    App[Spring Boot monolith]
    MySQL[(MySQL)]
    Redis[(Redis prod blacklist)]
    Pay[Paystack]
    Prom[Prometheus optional]
    Client --> App
    App --> MySQL
    App --> Redis
    App --> Pay
    Prom --> App
```

## C4 component

```mermaid
flowchart TB
    subgraph http [HTTP]
        Auth[AuthController]
        Books[BookController]
        Cart[CartController]
        Orders[OrderController]
        PayC[PaymentController]
        Admin[Admin controllers]
        Note[NotificationController]
    end
    subgraph domain [Services]
        US[UserService]
        BS[BookServiceImpl]
        CS[CartServiceImpl]
        OS[OrderServiceImpl]
        PS[PaymentServiceImpl]
        NS[NotificationService]
    end
    Auth --> US
    Books --> BS
    Cart --> CS
    Orders --> OS
    PayC --> PS
    Admin --> OS
    Admin --> PS
    Note --> NS
    US --> Ev[UserRegisteredEvent]
    Ev --> NS
    PS --> OS
    PS --> Prov[PaymentProvider]
```

## Registration sequence

See [03-end-to-end-workflows.md](03-end-to-end-workflows.md). Summary:

```mermaid
sequenceDiagram
    participant Client
    participant UserService
    participant MySQL
    participant Listener
    Client->>UserService: register
    UserService->>MySQL: user and cart
    UserService-->>Client: 201 after commit
    Listener->>MySQL: welcome REQUIRES_NEW
```

## Authentication

```mermaid
sequenceDiagram
    participant Client
    participant UserService
    participant Lock as AccountLockService
    participant AM as AuthenticationManager
    Client->>UserService: login
    UserService->>Lock: checkNotLocked
    UserService->>AM: authenticate
    UserService->>Lock: registerSuccess
    UserService-->>Client: JWT and refresh token
```

## Refresh and logout

```mermaid
sequenceDiagram
    participant Client
    participant UserService
    participant Tokens as RefreshTokenService
    participant Blacklist
    Client->>UserService: refresh
    UserService->>Tokens: rotate
    UserService-->>Client: new pair
    Client->>UserService: logout
    UserService->>Blacklist: jti
    UserService->>Tokens: delete refresh
```

## Cart

```mermaid
sequenceDiagram
    participant Client
    participant CartService
    participant MySQL
    Client->>CartService: addItem
    CartService->>MySQL: read stock, upsert line
    CartService-->>Client: cart
```

## Checkout and inventory lock

```mermaid
sequenceDiagram
    participant Client
    participant OrderService
    participant MySQL
    Client->>OrderService: checkout
    OrderService->>MySQL: FOR UPDATE books sorted by id
    OrderService->>MySQL: order, items, stock, clear cart
    OrderService-->>Client: PENDING_PAYMENT
```

## Payment intent and webhook

```mermaid
sequenceDiagram
    participant Client
    participant PaymentService
    participant Provider
    participant OrderService
    Client->>PaymentService: intent
    PaymentService->>Provider: createIntent inside TX
    Provider-->>Client: authorization URL
    Provider->>PaymentService: webhook
    PaymentService->>Provider: confirmPayment
    PaymentService->>OrderService: markPaid
```

## Reconciliation

There is no reconciliation job. The current substitute is client verify plus unpaid expiration:

```mermaid
sequenceDiagram
    participant Job as UnpaidOrderExpirationJob
    participant PaymentService
    participant OrderService
    Job->>PaymentService: expireStalePendingOrders
    PaymentService->>OrderService: cancelUnpaid
    Note over OrderService: restores stock, no provider call
```

## Order and payment state

```mermaid
stateDiagram-v2
    [*] --> PENDING_PAYMENT
    PENDING_PAYMENT --> CONFIRMED
    PENDING_PAYMENT --> PAYMENT_FAILED
    PENDING_PAYMENT --> CANCELLED
    PAYMENT_FAILED --> PENDING_PAYMENT
    CONFIRMED --> SHIPPED
    SHIPPED --> DELIVERED
    CONFIRMED --> CANCELLED
```

```mermaid
stateDiagram-v2
    [*] --> INITIATED
    INITIATED --> REQUIRES_ACTION
    REQUIRES_ACTION --> SUCCEEDED
    REQUIRES_ACTION --> FAILED
    SUCCEEDED --> REFUNDED
```

## Notification and retry

```mermaid
sequenceDiagram
    participant Listener
    participant Retry as RetryExecutor
    participant Policy as NotificationRetryPolicy
    participant Attempt as WelcomeNotificationAttempt
    Listener->>Retry: executeVoid
    Retry->>Attempt: create
    alt CannotAcquireLockException
        Retry->>Policy: shouldRetry
        Policy-->>Retry: true up to 3
    else other failure
        Policy-->>Retry: false
    end
```

## Transaction sketch

```mermaid
flowchart TB
    Reg[Register TX: user plus cart]
    Note[REQUIRES_NEW welcome]
    CartTX[Cart TX]
    Check[Checkout TX: stock and order]
    Intent[Intent TX includes Paystack]
    Hook[Webhook TX includes confirm]
    Reg --> Note
    Check --> Intent
    Intent --> Hook
```

## Trust boundary

```mermaid
flowchart LR
    Internet[Internet]
    Webhook[Public webhook]
    JWT[Authenticated API]
    Admin[Admin API]
    Internet --> Webhook
    Internet --> JWT
    JWT --> Admin
    Webhook --> ProviderCheck[Signature check]
```

## Monitoring

```mermaid
flowchart LR
    App[Actuator prometheus]
    Prom[Prometheus]
    Graf[Grafana]
    App --> Prom --> Graf
```

## Deployment

```mermaid
flowchart LR
    Dev[Compose: MySQL Redis App Prometheus Grafana]
    CI[GitHub Actions mvn verify]
    TF[Terraform staging source]
    CI --> Image[Container image when built]
    TF -.-> Image
```

The dotted line means the Terraform source expects an image variable. The workflow does not deploy while `DEPLOY_TO_AWS` is false.

## Service dependency

```mermaid
flowchart TB
    UserService --> AccountLock
    UserService --> RefreshTokens
    UserService --> CartRepository
    PaymentService --> OrderService
    PaymentService --> PaymentProvider
    OrderService --> BookRepository
    Listener --> RetryExecutor
    Listener --> WelcomeAttempt
    WelcomeAttempt --> NotificationService
```

## Failure propagation

```mermaid
flowchart TB
    PayFail[Paystack timeout during intent]
    PayFail --> TX[Local payment insert rolls back if the exception escapes]
    PayFail --> Unknown[If Paystack committed and the response was lost, local row is absent]
    Exp[Expiration]
    Exp --> Cancel[Order CANCELLED and stock restored]
    Cancel --> Stuck[markPaid then refuses CANCELLED]
    NoteFail[Welcome retry exhausted]
    NoteFail --> UserOk[User and cart remain]
```

---

# 17 — Future-state diagrams

Everything in this file is a proposal. None of it is implemented.

## Target still a modular monolith

```mermaid
flowchart LR
    Client --> API[Bookstore API]
    API --> MySQL[(MySQL)]
    API --> Redis[(Redis blacklist)]
    API --> Pay[Paystack]
    API --> Inbox[In-app inbox]
    Client --> WS[WebSocket gateway later]
    WS --> API
```

WebSocket is a later MVP on the same process, not a new service. Auth0 is a separate identity provider in front of, or instead of, local passwords. It is not required for the WebSocket MVP if the existing JWT is checked on the handshake.

## Notification MVP

```mermaid
sequenceDiagram
    participant Order as Order or payment TX
    participant Outbox as notification row or outbox
    participant Worker as Async notifier
    participant WS as WebSocket session
    participant Inbox as notifications table
    Order->>Outbox: insert event after business commit
    Worker->>Inbox: idempotent insert by reference
    Worker->>WS: push if a session exists
```

## Payment outside the transaction

```mermaid
sequenceDiagram
    participant API
    participant DB
    participant Pay as Paystack
    API->>DB: commit INITIATED payment
    API->>Pay: create or confirm
    API->>DB: new TX updates status
    Note over API: ambiguous timeout stays INITIATED for reconciliation
```

## Identity later

```mermaid
flowchart LR
    User --> Auth0[Auth0 or OIDC]
    Auth0 --> API[API validates JWT]
    API --> LocalUser[local user row linked by subject]
```

## Explicitly not the next step

Do not split catalogue, orders, and payments into services until the payment ambiguity and stock compensation rules are stable. A saga across three databases would copy today's checkout transaction and add failure modes the team does not yet operate.

---

# 18 — Gap analysis

Priority is a proposal for this codebase's maturity, not a corporate standard.

| ID | Pri | Domain | Description | Evidence | Impact | Proposal | Complexity | If postponed |
|---|---|---|---|---|---|---|---|---|
| G1 | P0 | Notifications | PATCH mark-as-read swaps arguments | `NotificationController` 96–107; failing test | users cannot mark read via PATCH | pass recipient id then notification id, matching PUT | low | broken client contract |
| G2 | P0 | Notifications | duplicate linked notifications | `V9` has no unique key; catch in `NotificationService` rethrows when reference id is present; failing concurrency test | duplicate inbox rows | unique index and insert-or-get | medium | wrong unread counts |
| G3 | P0 | Payments | provider HTTP inside the DB transaction | `PaymentServiceImpl.createIntent`, `handleWebhook`, `refund` | ambiguous charge or refund | commit a local intent, call provider, update in a new transaction | medium | double charge or refund without local state |
| G4 | P0 | Orders | expiration can cancel an order the provider already captured | `expireStalePendingOrders` does not call the provider; `markPaid` rejects non-`PENDING_PAYMENT` | customer charged, stock restored, order cancelled | before cancel, verify provider status; if captured, `markPaid` instead | medium | support incidents and stock drift |
| G5 | P1 | Inventory | catalogue `update` writes stock without the pessimistic lock | `BookServiceImpl.update` 86–104 versus `updateStock` | lost stock updates | use `findByIdForUpdate` for any stock write | low | oversell |
| G6 | P1 | Cart | no unique cart per user or line per book | `V4` | duplicate lines and carts | unique indexes | low | wrong totals |
| G7 | P1 | Identity | logout-all does not blacklist other access tokens | `UserService.logoutAll` | stolen access token lives until exp | store active jti or shorten access TTL further | medium | account takeover window |
| G8 | P1 | Identity | prod Redis host defaults to localhost | `application.properties` 46–47; prod file does not override host | health DOWN or blacklist fails | require `REDIS_HOST` in prod | low | false outages |
| G9 | P1 | Security | dev webhook secret has a literal default | `application-dev.properties` `payment.webhook-secret` | local webhook spoof if the port is exposed | no default in shared environments | low | forged local webhooks |
| G10 | P2 | Resilience | verification and inventory policies are unused | only the listener injects `RetryExecutor` | operators think retries exist | wire verification around `confirmPayment` only, or delete the unused beans until then | low | false confidence |
| G11 | P2 | Resilience | wrapped lock is not retried | `NotificationRetryPolicy` checks the outermost type | transient lock wrapped by a proxy is permanent | walk causes | low | dropped welcomes |
| G12 | P2 | Events | welcome event is not durable | no outbox | missed welcome after crash | query users without a welcome row, or an outbox | medium | silent data loss |
| G13 | P2 | Async | `CallerRunsPolicy` can run notifications on the HTTP thread | `AsyncConfig` 35 | slow register when saturated | `AbortPolicy` or a discard metric and a catch-up job | low | latency spikes |
| G14 | P2 | Money | prices are doubles | entity and `V2`/`V5` | rounding | minor units as integers | high | accounting disputes |
| G15 | P2 | Observability | no correlation id, traces, or alerts | pom and monitoring dir | slow incidents | request id filter, then Alertmanager | medium | long diagnosis |
| G16 | P2 | Schema | `PENDING` and payment `CANCELLED` look live but have no writer | enums | confusing admin transitions | remove or document as reserved | low | bad admin calls |
| G17 | P3 | Platform | config server and Eureka are unused | separate poms, no client | maintenance noise | keep out of the runtime until there is a second service | low | accidental complexity |
| G18 | P3 | Scale | rate limit is per JVM | `RateLimitConfig` | uneven limits | Redis Bucket4j only when Redis is actually required | medium | weak abuse control |
| G19 | P1 | API | two mark-read routes | PUT and PATCH | client confusion | one route after G1 | low | defects stay public |
| G20 | P2 | Tests | no checkout race test | no test class found | lock unproven under load | two threads, one copy | medium | oversell escapes |

Acceptance examples: G1 returns 200 and the path id. G2 concurrent creates return one row. G3 a forced timeout after a mock provider records a charge leaves a local row in a non-success state that reconciliation can see. G4 an order with a succeeded provider capture is not cancelled by the job.

Do not add a service mesh, a broker, or ITSM to close G1–G4.

---

# 19 — Implementation roadmap

The strategic order requested is preserved. Phases assume the working tree, not a rewrite.

## Phase A — Correctness before any realtime channel

- Objective: close G1, G2, and the stock-lock hole G5.
- Value: inbox and stock match what the code claims.
- Status: defects are implemented and tested as failures.
- Tasks: fix PATCH argument order; add a unique notification key and align the duplicate catch; lock stock on every stock write; add the missing unique cart constraints in a new Flyway version.
- Files: `NotificationController`, `NotificationService`, `V9` successor, `BookServiceImpl`, cart migration.
- Tests: existing PATCH and concurrency tests must pass without weakening assertions. Add a checkout race test.
- Done: those tests pass; migration applies on empty and existing databases.
- Rollback: application rollback only if the migration is backward compatible. A unique index may require a data cleanup first.
- Risk: a unique index fails to migrate if duplicates already exist.

## Phase B — Payment and order consistency

- Objective: no ambiguous provider call inside a transaction; expiration must not cancel a captured payment.
- Value: avoids charging a customer for a cancelled order.
- Prerequisite: Phase A is not strictly required, but do not start WebSockets while G3 and G4 are open.
- Tasks: split intent, webhook confirm, and refund into local commit, external call, local commit. Add a reconciliation query for `REQUIRES_ACTION` and for `CANCELLED` orders with a provider success. Teach expiration to verify before cancel.
- Files: `PaymentServiceImpl`, `UnpaidOrderExpirationJob`, `PaystackPaymentProvider`.
- Tests: mock provider that succeeds and then throws locally; expiration with a captured payment.
- Done: documented state for "provider unknown". No new charge on retry of the same idempotency key.
- Rollback: feature flag the new flow; keep the mock provider for tests.

## Phase C — WebSocket notification MVP

- Objective: push inbox events to a connected client. Start with welcome, then payment and order transitions.
- Value: the client stops polling as the only option. Polling stays as a fallback.
- Prerequisite: G1 and G2. Prefer G3 and G4 before payment pushes, so the UI does not announce a payment that expiration will undo.
- Status: no WebSocket code. Inbox read API exists.
- Tasks: STOMP or raw WebSocket on the same app; authenticate with the current JWT; authorize by user id; send after the notification row commits; idempotent consumer key `(recipient, type, reference)`.
- Files: new config and a listener beside `NotificationEventListener`. Security matchers.
- Tests: handshake rejects a missing JWT; user A does not receive user B's event; reconnect does not duplicate rows.
- Done: one end-to-end test with a test WebSocket client.
- Rollback: disable the endpoint and leave REST.
- Risk: `CallerRunsPolicy` and broadcast on the HTTP thread. Use the notification executor and drop or queue pushes.

## Phase D — Auth0 as a separate workstream

- Objective: learn and add OIDC without blocking Phase C.
- Status: not started. Local JWT works.
- Prerequisite: do not remove local login until an admin can still sign in.
- Tasks: external subject column, JWT issuer validation, account link, role mapping. MFA stays with the provider.
- Done: one pilot client can call `GET /api/orders` with an Auth0 access token. Local login still works or is explicitly retired.
- Risk: two identity systems during migration.

## Phase E — Resilience completion

- Objective: use or remove unused policies. Fix wrapped-lock retry. Add backoff only if the worker must not sleep.
- Prerequisite: Phase B for payment retries. Do not retry intent creation until the outcome is durable.
- Tasks: call `RetryExecutor` around `confirmPayment` for timeout and connection errors. Decide 5xx explicitly. Add exhausted-retry logging with user id. Optional outbox for registration.
- Done: a test shows `PaymentServiceImpl` retries a timeout and does not double-insert a payment.

## Phase F — Operations

- Objective: see the failures Phase B and E create.
- Tasks: correlation id, counters for timeout and caller-runs, one Alertmanager rule for payment ambiguity. Runbooks for refund mismatch and Redis loss. No ServiceNow until a human process exists.
- Done: a forced timeout increments a metric. An on-call note says who looks up the provider.

## Phase G — Cloud

- Objective: enable the existing Terraform and CI deploy only after secrets, remote state, and a staging smoke test.
- Status: modules exist, `DEPLOY_TO_AWS` is false.
- Prerequisite: prod `REDIS_HOST`, no default webhook secret, Prometheus not public, backup restore rehearsed once.
- Done: one staging task serves health and a mock or test-mode payment. Rollback is the previous image.

## Phase H — Extraction evaluation

- Objective: decide, not build, whether catalogue or payments should leave the monolith.
- Prerequisite: Phases B and F. A written saga for stock and payment.
- Done: a decision record that either keeps the monolith or names the first extracted boundary. No new service in this phase by default.

WebSocket MVP is Phase C, after correctness. Auth0 is Phase D and can proceed in parallel only if it does not change the JWT shape Phase C depends on without a versioned audience.

---

# 20 — Open questions

1. Is a first `ROLE_ADMIN` created by SQL, and where is that procedure documented?
2. Should `PENDING` remain a legal admin target? Checkout never sets it.
3. Should payment `CANCELLED` be written by expiration? Today the order is cancelled and the payment row can stay `REQUIRES_ACTION`.
4. Must Paystack idempotency keys be the same string as `payments.idempotency_key`? The provider class should be checked before changing retries.
5. What is the business TTL for a held stock reservation? The code uses `payment.intent-ttl-minutes` default 45. That may be a technical default, not a commercial rule.
6. Is currency always `GHS`? The entity default string is `USD`.
7. Are prices allowed to change between add-to-cart and checkout? Checkout uses the live price and does not warn.
8. Should logout-all revoke every access token immediately? The code does not.
9. Is the literal dev webhook secret acceptable on a laptop only? It must not be reused in any shared environment.
10. Was AWS staging destroyed, and is the Terraform state local and stale? This assessment did not call AWS.
11. Should HTTP 5xx on payment verification retry? The policy returns false. Product input is required.
12. Should a wrapped `CannotAcquireLockException` retry? The classifier says transient. The policy says no.
13. Is email ever required, or is the in-app inbox the only channel?
14. Are there legal retention rules for orders, payments, and notifications? None are in the repository.
15. Does `BookServiceImpl.delete` succeed when order items reference the book? The FK is `ON DELETE RESTRICT`. The service does not catch that case in the method body. Uncertainty: the exception type the client sees.
16. Does `carts.user_id` need a unique constraint before production data exists?
17. Which test profile should CI use for Testcontainers versus the service MySQL? Both can run. CI currently sets `test`.
18. Is `global-bundle.pem` required at runtime for RDS, and is it safe to commit? It was not read.

---

# 21 — Source evidence index

HEAD `d37b33c7ae14401fa9fcc345ac8a150674e90e53` on `develop`. Many of the notification and resilience paths are uncommitted. Line numbers refer to the working tree on 2026-12-17.

| Concern | Path |
|---|---|
| Build | `pom.xml` |
| Shared config | `src/main/resources/application.properties` |
| Dev / prod | `application-dev.properties`, `application-prod.properties` |
| Security rules | `src/main/java/com/bookstore/config/SecurityConfig.java` lines 85–130 |
| Register and login | `service/UserService.java` lines 54–159 |
| Checkout | `service/serviceImpl/OrderServiceImpl.java` lines 44–103 and 165–271 |
| Payments | `service/serviceImpl/PaymentServiceImpl.java` lines 70–320 |
| Cart | `service/serviceImpl/CartServiceImpl.java` |
| Books | `service/serviceImpl/BookServiceImpl.java`, `repository/BookRepository.java` |
| Notifications | `controller/NotificationController.java`, `service/NotificationService.java`, `service/WelcomeNotificationAttempt.java` |
| Event | `event/UserRegisteredEvent.java`, `event/listener/NotificationEventListener.java` |
| Retry | `resilience/RetryExecutor.java`, `config/ResilienceConfig.java`, `resilience/policy/*` |
| Async pool | `config/AsyncConfig.java` lines 18–41 |
| Jobs | `job/UnpaidOrderExpirationJob.java`, `RefreshTokenServiceImpl` scheduled method |
| Metrics | `metrics/BookstoreMetrics.java`, `metrics/NotificationExecutorMonitor.java` |
| Schema | `src/main/resources/db/migration/V1` through `V9` |
| Compose | `docker-compose.yml` |
| CI | `.github/workflows/ci-cd.yml` |
| Terraform | `infra/envs/staging/main.tf` |
| Unused servers | `src/config-server`, `src/discovery-server` |
| Tests | `src/test/java/com/bookstore` |

Controllers: `AuthController`, `BookController`, `CartController`, `OrderController`, `AdminOrderController`, `PaymentController`, `AdminPaymentController`, `NotificationController`.

Repositories: `UserRepository`, `BookRepository`, `CartRepository`, `CartItemRepository`, `OrderRepository`, `OrderItemRepository`, `PaymentRepository`, `RefreshTokenRepository`, `LoginAttemptRepository`, `NotificationRepository`.

Persistent entities: `User`, `Book`, `Cart`, `CartItem`, `Order`, `OrderItem`, `Payment`, `RefreshToken`, `LoginAttempt`, `Notification`. `BaseEntity` is a mapped superclass.
