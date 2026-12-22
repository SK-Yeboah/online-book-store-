# 21 — Source evidence index

HEAD `d37b33c7ae14401fa9fcc345ac8a150674e90e53` on `develop`. Many of the notification and resilience paths are uncommitted. Line numbers refer to the working tree on 2026-12-17.

| Concern | Path |
|---|---|
| Build | `pom.xml` |
| Shared config | `src/main/resources/application.properties` |
| Dev / prod | `application-dev.properties`, `application-prod.properties` |
| Security rules | `src/main/java/com/bookstore/config/SecurityConfig.java` lines 85–130 |
| Register and login | `service/UserService.java` lines 54–159 |
| Checkout | `service/serviceImpl/OrderServiceImpl.java` lines 44–103 and 165–271 |
| Payments | `service/serviceImpl/PaymentServiceImpl.java` lines 70–320 |
| Cart | `service/serviceImpl/CartServiceImpl.java` |
| Books | `service/serviceImpl/BookServiceImpl.java`, `repository/BookRepository.java` |
| Notifications | `controller/NotificationController.java`, `service/NotificationService.java`, `service/WelcomeNotificationAttempt.java` |
| Event | `event/UserRegisteredEvent.java`, `event/listener/NotificationEventListener.java` |
| Retry | `resilience/RetryExecutor.java`, `config/ResilienceConfig.java`, `resilience/policy/*` |
| Async pool | `config/AsyncConfig.java` lines 18–41 |
| Jobs | `job/UnpaidOrderExpirationJob.java`, `RefreshTokenServiceImpl` scheduled method |
| Metrics | `metrics/BookstoreMetrics.java`, `metrics/NotificationExecutorMonitor.java` |
| Schema | `src/main/resources/db/migration/V1` through `V9` |
| Compose | `docker-compose.yml` |
| CI | `.github/workflows/ci-cd.yml` |
| Terraform | `infra/envs/staging/main.tf` |
| Unused servers | `src/config-server`, `src/discovery-server` |
| Tests | `src/test/java/com/bookstore` |

Controllers: `AuthController`, `BookController`, `CartController`, `OrderController`, `AdminOrderController`, `PaymentController`, `AdminPaymentController`, `NotificationController`.

Repositories: `UserRepository`, `BookRepository`, `CartRepository`, `CartItemRepository`, `OrderRepository`, `OrderItemRepository`, `PaymentRepository`, `RefreshTokenRepository`, `LoginAttemptRepository`, `NotificationRepository`.

Persistent entities: `User`, `Book`, `Cart`, `CartItem`, `Order`, `OrderItem`, `Payment`, `RefreshToken`, `LoginAttempt`, `Notification`. `BaseEntity` is a mapped superclass.
