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
