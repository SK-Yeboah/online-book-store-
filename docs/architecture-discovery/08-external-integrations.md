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
