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
