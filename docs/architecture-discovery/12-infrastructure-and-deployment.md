# 12 — Infrastructure and deployment

## Local

`docker-compose.yml` runs MySQL 8.0, Redis 7, the app image, Prometheus, and Grafana. App profile `dev`. App waits for MySQL and Redis health. App health is `wget` on `/actuator/health`. Ports: MySQL `${DB_PORT:-3306}`, Redis 6379, app `${SERVER_PORT:-8080}`, Prometheus 9090, Grafana host 3001. Volumes: `mysql_data`, `prometheus_data`, `grafana_data`. No Redis volume, so blacklist data in a prod-like compose would vanish on recreate. Dev does not use Redis for the blacklist.

A developer can also run `./mvnw spring-boot:run` with profile `dev` against a host MySQL. That path does not start Redis. Dev health ignores Redis.

`Dockerfile` builds the Boot jar. This assessment did not re-read every instruction. Compose `build: .` uses it.

## Profiles

| | dev | prod | test | it |
|---|---|---|---|---|
| DB | env, createDatabaseIfNotExist | required env, SSL | CI MySQL `bookstore_test` | Testcontainers |
| Flyway | on | on, no baseline | see test properties | on |
| JWT | required env | required env | test secret in CI | test properties |
| Swagger | public | off | — | — |
| Prometheus | public default | admin only | — | — |
| Redis health | off | not disabled | — | off in it properties |

## Terraform (`infra/envs/staging`)

Modules: network, data (RDS and Redis endpoints), ALB with optional HTTPS, ECS service using the data endpoints and a container image variable. Monitoring module exists. Backend block is commented local-state guidance, not a configured remote backend. CI sets `DEPLOY_TO_AWS: 'false'`. This is deployable source, not evidence of a running cluster. Multi-AZ, backup retention, and desired count are module variables. Read `infra/modules/data/main.tf` before claiming Multi-AZ is on; this assessment did not treat variable defaults as a live setting.

Secrets in Terraform are variables (`paystack_secret_key`, `ghcr_token`, DB master secret ARN). Values were not read. ECS is wired to `db_master_user_secret_arn`, which is Secrets Manager-shaped. Confirm the module before calling Secrets Manager implemented.

## CI

`.github/workflows/ci-cd.yml`: push to `main` and `develop`, PR to `main`. Job `build-and-test` runs `./mvnw clean verify` with MySQL and Redis service containers and `SPRING_PROFILES_ACTIVE=test`. Later jobs build an image and can deploy to ECS only when the deploy flag is true. The flag is false.

CI MySQL is the `test` profile database. Notification `it` tests start their own Testcontainers MySQL and need Docker. CI has Docker on GitHub-hosted runners, so Testcontainers can work there. That was not re-executed for this document.

## Gaps

- One app process in Compose. No second instance.
- No backup job in Compose. RDS backup is only whatever the Terraform module sets.
- No remote Terraform state.
- Redis is a single container without persistence.
- Certificate bundle `global-bundle.pem` is in the tree. Its purpose is likely RDS TLS. It was not opened and must not be copied into docs.
- Horizontal scaling would split Caffeine rate limits and the Caffeine blacklist. Prod blacklist is Redis, so logout can be shared. Rate limits cannot.
- WebSocket stickiness is irrelevant until a WebSocket endpoint exists. ALB sticky sessions are not configured in the portion of `main.tf` read.

## Single points of failure today

The one JVM, one MySQL, and, in production as designed, one Redis for revocation. Paystack is an external SPOF for taking payment. The catalogue still reads if Paystack is down.
