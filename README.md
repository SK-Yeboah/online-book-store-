# Online Book Store API

Java 17 / Spring Boot REST API for an online bookstore: **register → browse → cart → checkout → pay → order confirmed**. There is no frontend in this repository.

| | |
|---|---|
| Runtime | Java 17, Spring Boot 3.5 |
| Data | MySQL 8 (Flyway), Redis |
| Auth | JWT access + DB refresh tokens, BCrypt, account lockout |
| Payments | Paystack **or** mock (`PAYMENT_PROVIDER`) |
| Local | Docker Compose (MySQL, Redis, app, Prometheus, Grafana) |
| Cloud | Terraform AWS staging (ECS Fargate, ALB, RDS, ElastiCache) — recreate when needed |
| CI | GitHub Actions: Maven tests, Trivy scan, GHCR image (deploys disabled) |

**Architecture (detailed):** [docs/architecture.md](docs/architecture.md)

---

## Buyer flow

```text
POST /api/auth/register
POST /api/auth/login          → accessToken + refreshToken
GET  /api/books
POST /api/cart/items          { bookId, quantity }
POST /api/orders/checkout     locks stock, order PENDING_PAYMENT
POST /api/payments/intent     Idempotency-Key required
     → Paystack checkout  or  mock webhook
GET  /api/payments/verify/{reference}   (webhook fallback)
     → order CONFIRMED
```

Checkout is **one database transaction**: lock books by id (`SELECT … FOR UPDATE`), create the order, decrement stock, clear the cart. Cart add is a soft stock check only.

---

## Quick start (Docker)

```bash
cp .env.example .env
# set JWT_SECRET:  openssl rand -hex 32
# set DB_PASSWORD (Compose default is root@123 if you leave it)

docker compose up -d --build
curl -s http://localhost:8080/actuator/health
./scripts/e2e-smoke.sh          # needs PAYMENT_PROVIDER=mock (Compose default)
```

| URL | Use |
|-----|-----|
| http://localhost:8080 | API |
| http://localhost:8080/swagger-ui.html | OpenAPI (dev) |
| http://localhost:9090 | Prometheus |
| http://localhost:3001 | Grafana (`admin` / `admin`) |

Run the JAR against Compose MySQL/Redis instead of the `app` container:

```bash
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run
```

---

## API (summary)

**Public:** `POST /api/auth/register`, `/login`, `/refresh` · `GET /api/books/**` · `GET /actuator/health` · `POST /api/payments/webhook/{provider}`

**Authenticated (Bearer JWT):** cart, checkout, own orders, payment intent, verify

**ADMIN:** `/api/admin/books`, `/api/admin/orders`, `/api/admin/payments` (refunds)

| Method | Path | Notes |
|--------|------|--------|
| POST | `/api/auth/login` | `JwtResponse` |
| POST | `/api/cart/items` | 201 |
| POST | `/api/orders/checkout` | 201, field `orderId` |
| POST | `/api/payments/intent` | header `Idempotency-Key` |
| POST | `/api/payments/webhook/mock` | header `X-Webhook-Secret` |
| POST | `/api/payments/webhook/paystack` | header `X-Paystack-Signature` |
| GET | `/api/payments/verify/{reference}` | Paystack fallback |

CSRF is disabled: the API is **stateless JWT**, not cookie sessions.

---

## Configuration

Copy [`.env.example`](.env.example). Important variables:

| Variable | Default | Notes |
|----------|---------|--------|
| `JWT_SECRET` | required | `openssl rand -hex 32` |
| `PAYMENT_PROVIDER` | `mock` in Compose | `paystack` for real test payments |
| `PAYMENT_WEBHOOK_SECRET` | `dev-webhook-secret` | mock webhooks |
| `SECURITY_RATE_LIMIT_*` | 60/min per IP | raise only for k6, then restore |
| `SPRING_PROFILES_ACTIVE` | `dev` / `prod` / `test` | prod: no secret defaults, Swagger off |

Flyway owns schema (`ddl-auto=validate`). Migrations: `src/main/resources/db/migration/V1`–`V8`.

---

## Tests and load

```bash
./mvnw verify                          # CI-equivalent
./scripts/e2e-smoke.sh                 # full mock checkout
k6 run scripts/e2e-checkout.js         # see docs/load-testing.md
```

k6 and `e2e-smoke.sh` **always** use `provider=mock`. If the app is on Paystack, those scripts fail at payment intent.

Staging soak (historical): 10 VUs × 2 minutes, ~10.5 checkouts/s, 0% HTTP fail, p95 e2e ~900ms, one Fargate task + `db.t4g.micro`.

---

## AWS

Terraform: [`infra/README.md`](infra/README.md). Staging **was applied and later destroyed** (NAT deleted). Recreate:

```bash
cd infra/envs/staging
cp terraform.tfvars.example terraform.tfvars   # gitignored; never commit secrets
terraform init && terraform apply
```

RDS is private: laptop `mysql` will time out. Seed via an ECS task in the VPC, not a public DB.

Paystack webhooks require `https://`. Without a domain, use the **verify** endpoint (or a tunnel). After `terraform apply`, the ECS service ignores task-definition drift — force a new deployment when you change the image or env.

CI deploy jobs are `if: false`. Checklist: [`docs/production-checklist.md`](docs/production-checklist.md).

---

## Project layout

```text
src/main/java/com/bookstore/   controllers, services, security, payment
src/main/resources/db/migration/
src/test/java/                 MockMvc / integration tests
scripts/                       e2e-smoke.sh, e2e-checkout.js (k6), seed
infra/                         Terraform modules + envs/staging
docs/                          architecture, ops, load, monitoring
.github/workflows/ci-cd.yml
```

`src/config-server` and `src/discovery-server` are **not** wired into the root Maven build. They are not required to run this API.

---

## Docs index

| Doc | Contents |
|-----|----------|
| [docs/architecture.md](docs/architecture.md) | Design: auth, checkout, payments, events, scaling |
| [docs/docker-schema.md](docs/docker-schema.md) | Flyway, ENUM pitfalls, unpaid-order job |
| [docs/load-testing.md](docs/load-testing.md) | k6, rate-limit window, Grafana |
| [docs/monitoring.md](docs/monitoring.md) | Prometheus/Grafana local; CloudWatch on AWS |
| [docs/production-checklist.md](docs/production-checklist.md) | Staging/prod gate |
| [docs/aws-restore-runbook.md](docs/aws-restore-runbook.md) | Manual AWS restore if not using Terraform |
| [infra/README.md](infra/README.md) | Terraform apply/destroy, HTTPS, CI vars |

Migration strategy (DDD / Strangler Fig, not implemented as services yet): [Google Doc](https://docs.google.com/document/d/1bwmTn3vxKs7sEFADCC9FQgNtdjz95xSuztoZFLtYUrE/edit?usp=sharing).
