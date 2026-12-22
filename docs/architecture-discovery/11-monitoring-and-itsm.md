# 11 — Monitoring and ITSM

## Present

- Actuator: health, info, and prometheus in the default exposure list. Prod exposes health and prometheus. Dev exposes all endpoints and always shows health details.
- HTTP latency histograms enabled (`management.metrics.distribution.percentiles-histogram.http.server.requests=true`).
- `BookstoreMetrics`: `bookstore.orders.checkout`, `bookstore.payments.intent.created`, `bookstore.payments.webhook`, `bookstore.orders.expired.unpaid`, `bookstore.payments.refund`.
- `NotificationExecutorMonitor`: executor gauges on a 5 second schedule.
- Prometheus scrape file `monitoring/prometheus.yml`. Grafana provisioning and a bookstore dashboard JSON.
- Logs: SLF4J on services. Login logs username length, not the full username, in some messages. Registration logs the username. No MDC correlation id was found. No OpenTelemetry or Brave dependency in `pom.xml`.

## Not present

Alertmanager rules, PagerDuty or Opsgenie config, ServiceNow, Jira Service Management, Zammad, incident deduplication, admin replay, audit table, runbooks tied to alerts. `docs/aws-restore-runbook.md` and `docs/monitoring.md` exist and were not re-verified line by line against Terraform. Treat them as prior documents, not as live alerts.

Redis health is disabled in dev only. Prod can show DOWN when Redis is absent even though the blacklist is the only Redis feature.

## Proposed metrics (not implemented)

| Domain | Signals |
|---|---|
| Identity | login success/failure, lockouts, refresh reuse, blacklist errors |
| Catalogue | search latency, zero-stock responses |
| Checkout | stock conflicts, lock wait, checkout rollback |
| Payments | intent timeout, webhook signature failure, verify 409, refund 502, paid-then-cancelled |
| Notifications | attempts, exhausted retries, queue depth, caller-runs count |
| Jobs | expired orders per run, cleanup deletions |

## Proposed escalation

These are not service commitments. No numeric SLO exists in the repository.

| Priority | Condition | Who | Human action |
|---|---|---|---|
| P0 | Provider timeout on intent or refund with unknown outcome | payments owner | look up the idempotency key at the provider before retrying |
| P0 | Webhook signature failures burst | payments owner | confirm the webhook secret and provider account |
| P1 | Redis blacklist errors in prod | identity owner | restore Redis; accept that existing access tokens live until exp |
| P1 | Notification executor queue near 100 or caller-runs | application owner | scale the pool or shed welcome work; do not block register |
| P2 | Unpaid expiration rate far above checkout rate | commerce owner | check webhook delivery |
| P3 | Prometheus down | platform | API keeps serving |

Readiness: Alertmanager, ServiceNow, Jira SM, and Zammad are not integrated. A webhook from Alertmanager would be new work. Do not add an ITSM product before the payment ambiguity and notification loss paths are visible as metrics.
