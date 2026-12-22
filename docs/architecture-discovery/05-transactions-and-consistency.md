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
