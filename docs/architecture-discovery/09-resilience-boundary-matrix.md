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
