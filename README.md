# Online Bookstore API

A Java 17 and Spring Boot backend for browsing books, managing a cart, reserving stock at checkout, and confirming payments. Customers can retrieve their orders and notifications. Administrators can manage inventory, update orders, and issue refunds.

This repository contains the API and its infrastructure, not a storefront. You can complete a purchase locally with the mock payment provider, without a Paystack account or a frontend.

[Quick start](#quick-start) · [REST API](#rest-api) · [Notifications](#notifications) · [Architecture](#architecture) · [Testing](#testing) · [Operations](#operations)

## Quick start

Install Git, Docker with Compose v2, OpenSSL, and curl. The checkout smoke test also uses Bash and Python 3. Docker builds the application; you only need a local JDK 17 for Maven commands.

```bash
git clone --branch develop https://github.com/SK-Yeboah/online-book-store-.git online-bookstore
cd online-bookstore
cp .env.example .env
openssl rand -hex 32
```

In `.env`, paste the generated value into `JWT_SECRET`. Set distinct local passwords for `DB_PASSWORD`, `RABBITMQ_PASSWORD`, and `GRAFANA_ADMIN_PASSWORD`. Keep `PAYMENT_PROVIDER=mock` and the example port settings for this walkthrough. Never commit `.env`.

```bash
docker compose up -d --build --wait
curl -fsS http://localhost:8080/actuator/health
```

Look for `"status":"UP"`, then open [Swagger UI](http://localhost:8080/swagger-ui.html) or [the OpenAPI document](http://localhost:8080/v3/api-docs). If startup fails, run `docker compose ps` and `docker compose logs app rabbitmq mysql`.

### Complete a mock purchase

Run these commands against a **local development stack**. The first adds a high-stock book if it is missing. The second creates a customer, adds the first catalog item to their cart, checks out, posts a mock payment webhook, and checks the final order status.

```bash
./scripts/seed-loadtest.sh
./scripts/e2e-smoke.sh
```

Expected output ends with `status=CONFIRMED` and `E2E smoke passed`. The script creates real rows in the local database and consumes stock. If you change the API port or mock secret, pass `BASE_URL` and `WEBHOOK_SECRET` to the smoke script. The latter must match the app's `PAYMENT_WEBHOOK_SECRET`.

Stop the stack with `docker compose down`. Named volumes retain data. Changing a password in `.env` does not rotate credentials in an existing MySQL or RabbitMQ volume.

### Run Spring Boot on the host

For development in an IDE, use the same `.env` and start only the backing services. Stop the Compose `app` first if it already owns port 8080.

```bash
docker compose up -d --wait mysql redis rabbitmq
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

To run on a different port, append `-Dspring-boot.run.arguments="--server.port=8081"`. For REST-only development, set `BOOKSTORE_WEBSOCKET_ENABLED=false`. The Compose `app` service still declares RabbitMQ as a dependency even when the flag is off.

## REST API

The examples use the default application port. This Bash session registers a local customer, obtains an access token without printing it, and retrieves their inbox. It requires `jq`.

```bash
API=http://localhost:8080
USER_NAME="reader-$(openssl rand -hex 4)"
PASSWORD=$(openssl rand -hex 16)

curl -fsS "$API/api/auth/register" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$USER_NAME\",\"email\":\"$USER_NAME@example.com\",\"password\":\"$PASSWORD\"}"

TOKEN=$(curl -fsS "$API/api/auth/login" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$USER_NAME\",\"password\":\"$PASSWORD\"}" | jq -er '.accessToken')

curl -fsS "$API/api/books?page=0&size=10"
curl -fsS "$API/api/v1/notifications" -H "Authorization: Bearer $TOKEN"
```

Registration returns `201` and creates a cart. The welcome notification is created asynchronously after the registration transaction commits, so the first inbox response may be empty.

### Authentication and authorization

- **Public:** registration, login, token refresh, catalog reads, and health checks. Payment webhooks use provider-specific verification instead of a customer JWT.
- **Customer:** send `Authorization: Bearer <accessToken>` for cart, order, payment, and notification requests. Spring Security uses stateless HTTP authentication.
- **Administrator:** `/api/admin/**` requires `ROLE_ADMIN`. Public registration creates a customer, not an administrator.

Login returns `accessToken` and `refreshToken`. By default, access tokens last 15 minutes and refresh tokens last seven days. Send `refreshToken` as a form parameter to `POST /api/auth/refresh` and store the rotated pair. `POST /api/auth/logout` takes the same parameter plus the access token. `POST /api/auth/logout-all` revokes the user's refresh tokens and blacklists the presented access token.

Passwords are hashed with BCrypt. Failed logins can lock an account. The IP rate limiter returns HTTP `429` with `Retry-After` when the request allowance is exhausted.

### From catalog to confirmed order

1. **Browse:** `GET /api/books` supports `search`, `category`, `author`, pagination, and sorting. Look up one book at `/api/books/{id}` or `/api/books/isbn/{isbn}`.
2. **Build a cart:** `POST /api/cart/items` with `{"bookId":42,"quantity":1}` using an actual catalog ID. Inspect it with `GET /api/cart`. Use `PATCH` or `DELETE` on `/api/cart/items/{bookId}` to change a line.
3. **Check out:** `POST /api/orders/checkout` returns `201` and an `orderId`. The order starts in `PENDING_PAYMENT`. Adding an item to a cart does not reserve it.
4. **Start payment:** `POST /api/payments/intent` with `{"orderId":123,"provider":"mock"}` using the returned ID. Supply an `Idempotency-Key` header. Reuse the key for retries of the same attempt; use a new key after a failed payment.
5. **Confirm:** `POST /api/payments/webhook/{provider}` accepts `X-Webhook-Secret` for mock callbacks or `X-Paystack-Signature` for Paystack. `GET /api/payments/verify/{reference}` provides a customer-authenticated fallback. Verify the result with `GET /api/orders/{id}`.

Administrators manage books under `/api/admin/books`, update order status with `PATCH /api/admin/orders/{id}/status`, and request a full refund with `POST /api/admin/payments/{id}/refund`.

## Notifications

### Persistent inbox

The server derives the recipient from the authenticated principal. Clients do not supply a customer ID.

- `GET /api/v1/notifications` — paginated inbox, newest first by default.
- `GET /api/v1/notifications/unread` and `GET /api/v1/notifications/unread-count` — unread items and badge count.
- `PUT` or `PATCH /api/v1/notifications/{id}/read` — mark one item read. Repeated calls preserve the original `readAt`.
- `PATCH /api/v1/notifications/read-all` — mark remaining unread items and return the number updated.

### WebSocket and STOMP

**Current scope:** authenticated subscriptions and RabbitMQ delivery are implemented and tested. The integration tests send messages through Spring's `SimpMessagingTemplate`. Creating a database notification does **not** yet automatically publish a WebSocket message. Use REST for notification history.

Connect a STOMP 1.2 client to `ws://localhost:8080/ws`, not directly to RabbitMQ. The HTTP upgrade is public; authentication happens on the STOMP connection frame. Development allows browser origins `http://localhost:3000`, `http://localhost:5173`, and `http://localhost:4200`.

```text
CONNECT
accept-version:1.2
host:localhost
Authorization:Bearer <accessToken>
```

After `CONNECTED`, subscribe to the exact logical destination below. These examples show headers only; a STOMP library handles frame termination.

```text
SUBSCRIBE
id:notifications-1
destination:/user/exchange/amq.direct/notifications
ack:auto
receipt:subscription-1
```

Wait for the matching `RECEIPT` before expecting delivery. Use unique subscription and receipt IDs. Only `id` and `destination` are required; `ack`, if present, must be `auto`. Do not repeat the JWT on `SUBSCRIBE` or add broker queue options.

Spring uses the verified database user ID to resolve the destination for each subscribed session. Explicit user IDs, direct broker subscriptions, and client `SEND` frames are denied, including for administrators. The session registry tracks the connection, customer, token ID, and expiration; this alone does not automatically close an established connection on token expiry or logout.

## Architecture

The root Maven project builds one Spring Boot 3.5 application. The config and discovery servers under `src/` are not required to run it.

```mermaid
flowchart LR
    Client[API client] -->|REST| API[Spring MVC + Security]
    API --> Services[Bookstore services]
    Services -->|JPA + SQL| DB[(MySQL 8)]
    Services -->|Payment intent and verification| Payments[Mock or Paystack]
    API -->|Token revocation in prod| Redis[(Redis)]
    Client -->|WebSocket /ws| STOMP[STOMP security + user destinations]
    STOMP <-->|Broker relay| Broker[RabbitMQ]
    Prometheus -->|Actuator metrics| API
    Grafana --> Prometheus
```

- **Inventory:** [checkout](src/main/java/com/bookstore/service/serviceImpl/OrderServiceImpl.java) locks book rows in ID order, validates stock, saves order lines, decrements inventory, and clears the cart in one transaction.
- **Payments:** the [payment service](src/main/java/com/bookstore/service/serviceImpl/PaymentServiceImpl.java) reuses active intents and handles repeated callbacks for terminal payments. A scheduled job checks stale orders before cancelling unpaid ones and restoring stock.
- **Notifications:** a unique constraint on `(recipient_id, idempotency_key)` prevents duplicate inserts. Marking one item as read locks that notification row and records `readAt` at MySQL microsecond precision. The [Flyway migrations](src/main/resources/db/migration/) include the inbox schema and idempotency constraint in V9 and V10.
- **Security:** HTTP and STOMP share [JWT verification](src/main/java/com/bookstore/security/JwtAuthenticationService.java). The [WebSocket security policy](src/main/java/com/bookstore/config/WebSocketSecurityConfig.java) separately authorizes each inbound message.

### Project layout

```text
src/main/java/com/bookstore/    REST controllers, services, persistence, security, payments
src/main/resources/             Spring profiles, logging, and Flyway migrations
src/test/java/com/bookstore/    Unit, MockMvc, concurrency, and Testcontainers tests
scripts/                        Catalog seed, checkout smoke test, and k6 scenarios
monitoring/                     Prometheus configuration and Grafana dashboards
infra/                          RabbitMQ plugins and Terraform infrastructure
docs/                           Architecture, configuration, and operations guides
```

## Configuration

Activate exactly one supported Spring profile. There is no implicit development profile. Start with [`.env.example`](.env.example) for local use; see [configuration management](docs/configuration-management.md) for the full variable reference.

- `dev` — local MySQL, Flyway, Swagger, and a Caffeine token blacklist. Compose and `.env.example` select mock payments. Without `PAYMENT_PROVIDER`, the standalone development profile defaults to Paystack.
- `test` — mock payments, WebSocket off, Hibernate `create-drop` on `bookstore_test`. Use a disposable MySQL server.
- `it` — MySQL Testcontainers with Flyway and schema validation. WebSocket integration tests explicitly enable the relay and supply their own RabbitMQ container.
- `prod` — platform-supplied secrets, HTTPS origins, Redis token blacklist, and Swagger disabled. WebSocket is off unless enabled and configured.

`CORS_ALLOWED_ORIGINS` controls production browser origins for HTTP and WebSocket. Set `BOOKSTORE_WEBSOCKET_ENABLED=true` only with a reachable STOMP relay and its `RABBITMQ_*` settings. The first WebSocket message timeout defaults to 10 seconds. Compose enables the [RabbitMQ STOMP and management plugins](infra/rabbitmq/enabled_plugins).

## Testing

Use the Maven wrapper with JDK 17. The first command runs unit tests without external services. The second requires a running Docker engine; Spring manages the MySQL and RabbitMQ containers and uses a random application port.

```bash
./mvnw test -Dtest=NotificationTest,WebSocketSecurityConfigTest,StompAuthenticationInterceptorTest
./mvnw test -Dtest='WebSocket*IntegrationTest'
```

The WebSocket suite checks broker availability, JWT rejection, subscription permissions, customer isolation, multi-device delivery, and removal of temporary RabbitMQ queues and bindings.

### Full build

Run `./mvnw clean verify` from a clean checkout with Docker available. The `test` profile needs a separate MySQL service in addition to the containers managed by `it`. **Do not point it at a development or production database.** This Bash example gives the test database a random local port and removes only the container it created:

```bash
(
  set -eu
  export DB_PASSWORD="$(openssl rand -hex 16)"
  export MYSQL_ROOT_PASSWORD="$DB_PASSWORD"
  db=$(docker run --rm -d -p 127.0.0.1::3306 -e MYSQL_ROOT_PASSWORD \
    -e MYSQL_DATABASE=bookstore_test mysql:8.0)
  trap 'docker rm -fv "$db" >/dev/null' EXIT
  docker exec "$db" sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysqladmin --wait=60 -h 127.0.0.1 -uroot ping'
  address=$(docker port "$db" 3306/tcp)
  DB_HOST=127.0.0.1 DB_PORT="${address##*:}" DB_USERNAME=root \
    SPRING_PROFILES_ACTIVE=test ./mvnw clean verify
)
```

Surefire writes reports to `target/surefire-reports/`. For load testing, use the mock provider and follow the [k6 guide](docs/load-testing.md) before running `k6 run scripts/e2e-checkout.js`.

## Operations

With the full Compose stack running, open [Prometheus](http://localhost:9090), [Grafana](http://localhost:3001), or [RabbitMQ management](http://localhost:15673). Use your local credentials. The STOMP listener is on `127.0.0.1:61613`. Production requires administrator access for `/actuator/prometheus`.

The [GitHub Actions workflow](.github/workflows/ci-cd.yml) runs Maven verification with MySQL and Redis, uploads test reports, and runs Trivy after a successful build. Successful pushes to `main` or `develop` can publish an image to GHCR. AWS deployment jobs are disabled.

The [Terraform staging configuration](infra/envs/staging/) describes an AWS network, load balancer, ECS service, RDS, and ElastiCache. It is not required for local development. Review the [infrastructure guide](infra/README.md) before provisioning billable resources.

### Further reading

- [Application architecture](docs/architecture.md) and [architecture discovery](docs/architecture-discovery/README.md)
- [Docker, Flyway, and schema troubleshooting](docs/docker-schema.md)
- [Monitoring and dashboards](docs/monitoring.md)
- [Production checklist](docs/production-checklist.md) and [AWS restore runbook](docs/aws-restore-runbook.md)
- [Proposed service migration strategy](https://docs.google.com/document/d/1bwmTn3vxKs7sEFADCC9FQgNtdjz95xSuztoZFLtYUrE/edit?usp=sharing)
