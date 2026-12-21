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
