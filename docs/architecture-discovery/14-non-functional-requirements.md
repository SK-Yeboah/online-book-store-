# 14 — Non-functional requirements

No SLI, SLO, RTO, RPO, error budget, retention period, or peak-concurrency target is defined in code or in a requirements file. Do not invent numbers. The rows below say what the system does and what is missing.

| Quality | What exists | Gap |
|---|---|---|
| Availability | one process, health check, Compose restart | no second instance, no multi-AZ proof |
| Reliability | transactions around checkout; payment confirm before mark paid; notification retry for one exception | provider calls inside transactions; lost events; expiration can fight a captured payment |
| Scalability | stateless JWT; prod blacklist in Redis | Caffeine rate limit; single scheduler; pessimistic locks on hot books |
| Performance | pagination; open-in-view off; book filters | leading-wildcard LIKE; order list N+1; DOUBLE money |
| Security | BCrypt, JWT, RBAC, webhook signature, lockout | no MFA, logout-all gap, public Swagger in dev, PATCH bug |
| Maintainability | packages and Flyway | two retry configs, two transaction annotations, docs drift |
| Modularity | service boundaries inside one schema | payment service calls order service in-process; extraction would need a saga |
| Observability | Actuator, five business counters, executor gauges | no traces, no correlation id, no alerts |
| Recoverability | Flyway, idempotency key, refresh cleanup | no tested backup restore in this assessment; runbook file exists |
| Auditability | logs and refund counter | no audit table for admin actions |
| Data integrity | unique keys and FKs | stock not a check constraint; cart and notification uniqueness missing |
| Privacy | passwords hashed; some logs avoid full usernames | registration still logs username; email stored in clear; no retention delete |
| Supportability | actuator health | no replay tool, no ITSM |
| Cost | one small Compose stack; ECS variables for cpu and memory | no cost model |

Definitions still required before production claims: SLI for checkout and payment success, SLO for API availability, RTO and RPO for MySQL, retention for refresh tokens and notifications, and a peak concurrent checkout assumption for lock and pool sizing. Hikari max 20 is a configuration default, not a capacity plan.
