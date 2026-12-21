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
