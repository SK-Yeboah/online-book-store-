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
