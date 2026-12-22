# 06 — Security and identity

## What is implemented

Stateless session (`SessionCreationPolicy.STATELESS`). CSRF disabled because the API does not use cookies for authentication. CORS allows configured origins, methods, and headers `Authorization`, `Content-Type`, `Accept`, `Idempotency-Key`, `X-Paystack-Signature`, `X-Webhook-Secret`. Credentials are allowed.

Filter order: `RateLimitFilter` at highest precedence when enabled, then `JwtFilter` before `UsernamePasswordAuthenticationFilter`.

`JwtFilter` skips when the header is absent (the request continues and authorization decides). A present Bearer token is parsed, rejected if the `jti` is blacklisted, and turned into `UserPrincipal`.

Passwords: BCrypt strength from `security.password-encoder.strength` default 12. The encoder bean is the one `DaoAuthenticationProvider` uses.

Roles: `ROLE_USER` and `ROLE_ADMIN` on `User.Role`. Method security is enabled. The matchers in `SecurityConfig` lines 88–109 are the enforcement point. No `@PreAuthorize` inventory was required for the controllers inspected; admin paths use the request matcher.

## Token lifecycle

```mermaid
stateDiagram-v2
    [*] --> Issued: login or refresh
    Issued --> Blacklisted: logout of this access token
    Issued --> Expired: exp claim
    Blacklisted --> Rejected: JwtFilter
    Expired --> Rejected: parser
```

Refresh tokens are random rows, not JWTs. Rotation invalidates the previous row by marking it used. Presenting a used token revokes all refresh tokens for the user. Access tokens already issued to other devices are not blacklisted on logout-all.

Blacklist store: `CaffeineTokenBlacklist` when the profile is not `prod`. `RedisTokenBlacklist` when the profile is `prod` (`TokenBlacklistConfig`). TTL is the remaining access-token life. Redis down in production means logout cannot revoke, or login/logout fails when the blacklist is written. Dev disables Redis health (`application-dev.properties`). Prod does not set `management.health.redis.enabled=false`, and `spring.data.redis.host` defaults to localhost for every profile (`application.properties` lines 46–47).

## Protected endpoints

| Matcher | Rule |
|---|---|
| POST `/api/auth/register`, `/login`, `/refresh` | public |
| GET `/api/books/**` | public |
| GET `/actuator/health`, `/actuator/info` | public |
| GET `/actuator/prometheus` | public if `security.actuator.prometheus-public=true`, else `ADMIN` |
| Swagger paths | public if `security.swagger-public=true` |
| POST `/api/payments/webhook/**` | public |
| `/api/admin/**` | `ADMIN` |
| everything else | authenticated |

Logout requires authentication, so a caller must still possess a token that passes `JwtFilter`.

## Webhook trust

The webhook is public. Trust is the provider's signature check inside `parseAndVerifyWebhook`. A missing or wrong signature must fail inside the provider. This assessment did not re-read every branch of `PaystackPaymentProvider`. The service refuses a provider name that does not match the payment row (lines 147–152). Replay of a terminal payment does not change state.

## Secrets

Names only: `JWT_SECRET`, `DB_PASSWORD`, `DB_USERNAME`, `PAYSTACK_SECRET_KEY`, `PAYSTACK_PUBLIC_KEY`, `PAYMENT_WEBHOOK_SECRET`. Dev reads `JWT_SECRET` and Paystack keys from the environment. Optional `.env` import is in `application.properties` line 2. `.env` must not be committed. `global-bundle.pem` is in the tree and was not opened.

Prod requires `JWT_SECRET` with no default. Dev has no default either. A boot without the profile that defines `jwt.secret` fails placeholder resolution.

Docker Compose interpolates `JWT_SECRET` and Paystack keys from the host environment. The MySQL service has a local default password in the compose file. That default is a local-only risk. It is not repeated here.

## Resource ownership

Orders: `findByIdAndUser_Id`. Payments verify: compare `payment.order.user.id` to the caller. Notifications: repository methods take the principal's user id. Cart: cart is loaded by user id. Admin endpoints do not check ownership because the role is global.

The PATCH notification handler passes the path id as the recipient id. That is an authorization bug as well as a routing bug: `markAsRead` looks up the notification by the wrong identifier and returns not found rather than another user's row. It fails closed. It does not leak another user's notification. It also does not mark the intended row.

## Gaps found by reading code

- No password reset, email verification, or MFA.
- No admin user-management API.
- Logout-all does not revoke other access tokens.
- Rate limit is per process and per IP. It is not on the JWT subject. A shared NAT shares one bucket.
- Webhook is unauthenticated at the Spring layer. Signature quality depends on the provider adapter.
- CORS allow-credentials with JWT in the Authorization header is unnecessary. It is not by itself a token leak.
- Swagger and Prometheus are public in the default and dev settings.
- No audit log of admin refunds beyond application logs and a Micrometer counter.
- Account lock is per username, not per IP. Rate limit is per IP, not per username. They do not share a model.

## Identity readiness (not implemented)

| Future capability | Current base | Gap |
|---|---|---|
| Auth0 / OIDC / OAuth PKCE | local username and BCrypt | no issuer, no authorization-code client, no external `sub` |
| MFA | none | no second factor store |
| Federated identity and account linking | none | `user` has no external subject column |
| Provisioning | register assigns `ROLE_USER` only | no SCIM, no admin invite |
| Centralized authorization | role on the user row and URL matchers | no policy engine |
| WebSocket auth | no WebSocket endpoint | would need a handshake that checks the same JWT and ownership |

These are absences, not partial integrations. Adding Auth0 is a new workstream. It should not be folded into the notification MVP.

```mermaid
flowchart LR
    Client --> RateLimit
    RateLimit --> JwtFilter
    JwtFilter --> Blacklist
    JwtFilter --> SecurityChain
    SecurityChain --> Controllers
    Controllers --> OwnershipChecks
```
