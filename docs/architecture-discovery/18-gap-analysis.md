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
