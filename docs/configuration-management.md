# Configuration management

The bookstore is one Spring Boot application. The same JAR runs in development, automated tests, Docker Compose, and production. Behaviour changes only through an explicitly activated profile and externally supplied values.

Supported profiles: `dev`, `prod`, `test`, `it`.

No profile is active by default. Starting the process without one of those profiles fails immediately.

## Architecture

```mermaid
flowchart TD
  cli["Maven, JAR args, SPRING_PROFILES_ACTIVE, Compose, ECS, @ActiveProfiles"]
  guard["Profile compatibility check"]
  shared["application.properties"]
  profile["application-dev / prod / test / it"]
  env["OS environment and command-line arguments"]
  dotenv["Optional .env import"]
  origins["TrustedOriginProperties"]
  cors["HTTP CORS in SecurityConfig"]
  ws["WebSocket handshake origins"]
  relay["WebSocketRelayProperties and RabbitMQ STOMP relay"]

  cli --> guard
  dotenv --> shared
  shared --> profile
  profile --> env
  env --> origins
  origins --> cors
  origins --> ws
  env --> relay
```

HTTP CORS and the WebSocket handshake use the same validated origin list. They remain separate enforcement points. Broker settings stay in `WebSocketRelayProperties`.

## Property loading and precedence

Highest precedence wins:

1. Command-line arguments, including `--spring.profiles.active` and `--server.port`
2. OS environment variables, including Compose and ECS task environment
3. Profile-specific files: `application-{profile}.properties`
4. Shared `application.properties`
5. Optional `.env` imported by `spring.config.import=optional:file:.env[.properties]`

Spring Boot does not load `.env` as operating-system environment variables. The import adds a property source. A real environment variable still overrides the same key from `.env`.

`.env` is for local development only. Production must inject secrets from the platform.

## Configuration files

| File | Responsibility |
| --- | --- |
| `src/main/resources/application.properties` | Settings shared by every profile. No development origins, no credential fallbacks, WebSocket off by default. |
| `src/main/resources/application-dev.properties` | Local MySQL, approved localhost origins, Caffeine-friendly Redis health disable, developer tooling, local RabbitMQ. |
| `src/main/resources/application-prod.properties` | Required platform values, HTTPS origins, locked Actuator and Swagger, Redis host required, no mock payment fallback. |
| `src/test/resources/application-test.properties` | `bookstore_test` schema, Flyway off, mock payments, WebSocket off. |
| `src/test/resources/application-it.properties` | Testcontainers integration profile, WebSocket off. |
| `src/main/resources/logback-spring.xml` | Human-readable logs for `dev` and default logging, JSON logs for `prod`. |
| `.env.example` | Placeholder names for local setup. |
| `docker-compose.yml` | Local MySQL, Redis, RabbitMQ, and the `dev` application container. |
| `Dockerfile` | Builds the JAR. The image does not choose a profile. |

The config server, config repository, and discovery server are not part of this runtime path.

## Environment variable reference

| Variable | Used by | Notes |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | All launches | Must be exactly one of `dev`, `prod`, `test`, `it` |
| `SERVER_PORT` | All | Default `8080` |
| `DB_HOST` `DB_PORT` `DB_NAME` `DB_USERNAME` `DB_PASSWORD` | `dev`, `prod` | Test profile hardcodes `bookstore_test` |
| `JWT_SECRET` | All except test fixtures | Required. No production fallback |
| `JWT_ACCESS_TOKEN_EXPIRATION` `JWT_REFRESH_TOKEN_EXPIRATION` | All | Milliseconds |
| `REDIS_HOST` `REDIS_PORT` | All | Production requires `REDIS_HOST` |
| `CORS_ALLOWED_ORIGINS` | `prod` | Comma-separated HTTPS origins |
| `PAYMENT_PROVIDER` | `dev`, `prod` | Production has no mock default |
| `PAYMENT_CALLBACK_URL` `PAYMENT_WEBHOOK_SECRET` | `dev`, `prod` | Production requires both |
| `PAYSTACK_SECRET_KEY` `PAYSTACK_PUBLIC_KEY` | Paystack mode | Injected secrets |
| `PAYMENT_CURRENCY` | All | Default `GHS` |
| `BOOKSTORE_WEBSOCKET_ENABLED` | All | `true` or `false` |
| `RABBITMQ_HOST` `RABBITMQ_STOMP_PORT` `RABBITMQ_USERNAME` `RABBITMQ_PASSWORD` `RABBITMQ_VIRTUAL_HOST` | When WebSocket is enabled | Password is never logged |
| `RABBITMQ_MANAGEMENT_PORT` | Compose | Host port, default `15673` |
| `ACTUATOR_PROMETHEUS_PUBLIC` `SECURITY_SWAGGER_PUBLIC` | `dev` | Forced off in `prod` |
| `SECURITY_RATE_LIMIT_CAPACITY` `SECURITY_RATE_LIMIT_REFILL_PER_MINUTE` | All | Default 60 |
| `SECURITY_LOCKOUT_*` | All | Account lockout |

## Profile activation

Maven:

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Environment variable:

```bash
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run
```

Packaged JAR:

```bash
java -jar target/online-bookstore-0.1.0.jar --spring.profiles.active=prod
```

Docker Compose sets `SPRING_PROFILES_ACTIVE=dev` on the `app` service.

AWS ECS staging task definition sets `SPRING_PROFILES_ACTIVE=prod`.

Tests use `@ActiveProfiles("test")` or `@ActiveProfiles("it")`. CI also sets `SPRING_PROFILES_ACTIVE=test`.

`dev` and `prod` cannot be active together. `prod` cannot be combined with `test` or `it`.

## Local development

1. Copy `.env.example` to `.env` and replace placeholders.
2. Start MySQL, Redis, and RabbitMQ.
3. Activate `dev`.

```bash
docker compose up -d mysql redis rabbitmq
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

If port 8080 is already taken:

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev -Dspring-boot.run.arguments=--server.port=8081
```

Development origins:

- `http://localhost:3000`
- `http://localhost:5173`
- `http://localhost:4200`

The development token blacklist uses Caffeine. Redis health checks stay disabled.

## Docker Compose

```bash
docker compose up -d --build
```

The application container uses:

- profile `dev`
- `DB_HOST=mysql`
- `REDIS_HOST=redis`
- `RABBITMQ_HOST=rabbitmq`
- `RABBITMQ_STOMP_PORT=61613`

Host ports:

- STOMP: `127.0.0.1:61613`
- Management: `127.0.0.1:15673`

RabbitMQ keeps the existing management and STOMP plugins and the `rabbitmq_data` volume.

## Production requirements

Activate `prod` and supply at least:

- `JWT_SECRET`
- `DB_HOST` `DB_NAME` `DB_USERNAME` `DB_PASSWORD`
- `REDIS_HOST`
- `CORS_ALLOWED_ORIGINS` with HTTPS hostnames only
- `PAYMENT_PROVIDER`
- `PAYMENT_CALLBACK_URL`
- `PAYMENT_WEBHOOK_SECRET`
- Paystack keys when the provider is `paystack`

Production rejects:

- wildcard origins
- HTTP origins
- localhost and loopback origins
- literal IP origins
- missing secrets

WebSocket stays off until `BOOKSTORE_WEBSOCKET_ENABLED=true` and broker settings are supplied. Current Terraform does not provision RabbitMQ, TLS to a broker, or WebSocket idle-timeout settings. Those remain open infrastructure work.

## Security validation rules

`TrustedOriginProperties` always rejects:

- empty lists
- blank entries
- `*`
- credentials in the origin
- paths, queries, and fragments
- schemes other than HTTP or HTTPS

When `prod` is active, the same bean also requires HTTPS and rejects localhost and literal IP addresses. That check is tied to the profile, not to a boolean property.

`/ws` remains authenticated. This change does not add JWT handshake authentication or subscription authorization.

## WebSocket enablement

| Profile | Default |
| --- | --- |
| shared / no override | disabled |
| `dev` | enabled |
| `test` `it` | disabled |
| `prod` | disabled until `BOOKSTORE_WEBSOCKET_ENABLED=true` |

When enabled, the application registers `/ws`, uses `/user` destinations, and relays through `/exchange`. Relay host, port, username, password, and virtual host are validated.

When disabled, the STOMP relay is not created and RabbitMQ credentials are not required. REST notification endpoints continue to work.

## RabbitMQ failure behaviour

| Situation | Behaviour |
| --- | --- |
| Invalid origins or mixed profiles | Startup fails |
| WebSocket enabled and broker settings missing or invalid | Startup fails |
| WebSocket disabled | Startup continues without RabbitMQ |
| Valid configuration loaded, broker later unreachable | HTTP APIs continue. The relay logs connection failures and retries. Real-time delivery is unavailable until the broker returns. |

## Configuration matrix

| Setting | `dev` | `test` | `it` | Compose | `prod` |
| --- | --- | --- | --- | --- | --- |
| Profile source | explicit | `@ActiveProfiles` / CI | `@ActiveProfiles("it")` | `SPRING_PROFILES_ACTIVE=dev` | ECS or JAR argument |
| Origins | localhost 3000, 5173, 4200 | `http://localhost:3000` | `http://localhost:3000` | dev origins | `${CORS_ALLOWED_ORIGINS}` HTTPS only |
| WebSocket | enabled | disabled | disabled | enabled | disabled until explicitly enabled |
| RabbitMQ host | `localhost` | unused | unused | `rabbitmq` | `${RABBITMQ_HOST}` when enabled |
| STOMP port | 61613 | unused | unused | 61613 | `${RABBITMQ_STOMP_PORT:61613}` |
| Credentials | `.env` / environment | not required | not required | Compose environment | platform secrets when enabled |
| Token blacklist | Caffeine | Caffeine | Caffeine | Caffeine | Redis |
| Payment provider | `${PAYMENT_PROVIDER:paystack}` | `mock` | `mock` | Compose default `mock` | `${PAYMENT_PROVIDER}` required |
| Actuator | all endpoints | health, prometheus | health | dev exposure | health, prometheus |
| Swagger | public | unused | unused | public | disabled |

## Troubleshooting

| Symptom | Likely cause |
| --- | --- |
| `No profile is active by default` | Start with `dev`, `prod`, `test`, or `it` |
| `Incompatible Spring profiles` | More than one of those profiles is active |
| `Could not resolve placeholder 'jwt.secret'` | `JWT_SECRET` is missing |
| Trusted origin validation failure | Empty, wildcard, malformed, or production-invalid origin |
| Relay property validation failure | WebSocket is enabled and a broker field is blank or the port is invalid |
| Compose app cannot reach RabbitMQ | App must use host `rabbitmq` and port `61613`, not `localhost` |
| Tests touch the development database | `application-test.properties` must keep `bookstore_test` and must not read `DB_NAME` |
| Production starts with Swagger or public Prometheus | `prod` is not active |
