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
