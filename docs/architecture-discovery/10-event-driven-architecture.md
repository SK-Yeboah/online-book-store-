# 10 — Asynchronous and event-driven architecture

## Event catalogue

| Event | Producer | Payload | Consumer | Thread | Transaction |
|---|---|---|---|---|---|
| `UserRegisteredEvent` | `UserService.register` line 76 | `userId` only | `NotificationEventListener.handleNotificationEvent` | `notificationExecutor-*` after commit | listener is not transactional; attempt is `REQUIRES_NEW` |

No other `publishEvent` call was found. No payment, order, or stock events.

Delivery is in-process Spring events. It is not durable. A crash after commit and before the listener runs drops the welcome notification. A rollback drops the event because the phase is `AFTER_COMMIT`. `NotificationRetryIntegrationTest` covers that rollback case.

Duplicate processing: the listener has no idempotency key. A repeated event would insert another welcome row because `referenceId` is null and the duplicate lookup is skipped. Normal registration publishes once.

## Executor

`AsyncConfig.notificationExecutor`: core 5, max 20, queue 100, keep-alive 60s, `CallerRunsPolicy`, wait for tasks on shutdown, 30s termination.

`CallerRunsPolicy` runs the task on the calling thread when the pool and queue are full. For `@Async`, the caller of the rejected task is the thread that submitted it. After commit, that submitter is the thread finishing the registration transaction, which is the HTTP request thread. Under saturation, welcome creation runs on the HTTP thread after the transaction has committed. It does not hold the registration transaction. It does hold the HTTP response until the attempt and its retries finish. With a 2s wait and 3 attempts, a saturated pool can add several seconds to `POST /register`.

Shutdown: queued tasks run, then the pool waits up to 30 seconds. Tasks still running after that are dropped. Those welcome notifications are lost.

There is no custom `AsyncUncaughtExceptionHandler` in production. Exhausted retries are logged by Spring's default handler and then discarded.

`NotificationExecutorMonitor` records pool metrics every 5 seconds.

```mermaid
flowchart TD
    HTTP[HTTP thread] --> TX[register TX commit]
    TX --> Submit[submit listener]
    Submit --> Pool{pool and queue full?}
    Pool -->|no| Workers[notificationExecutor]
    Pool -->|yes CallerRunsPolicy| HTTP
    Workers --> Retry[RetryExecutor 3 x 2s]
    HTTP --> Retry
    Retry --> DB[(notifications)]
```

## Schedulers

`@EnableScheduling` is declared twice. The three jobs share the default single-thread scheduler unless a `TaskScheduler` bean overrides it. A slow expiration batch can delay refresh-token cleanup and the metrics tick. That coupling is a limitation.

## Readiness for later mechanisms

| Mechanism | Ready? |
|---|---|
| Exponential backoff and jitter | no, waits are fixed `Duration` in properties |
| Non-blocking retry scheduling | no, Resilience4j retry sleeps the worker |
| Persistent failed-event recovery | no |
| Transactional outbox | no table, no relay |
| RabbitMQ | no dependency, no listener |
| Dead letter | no |
| Idempotent consumers | welcome consumer is not idempotent |
| Reconciliation of missing welcomes | possible by SQL, not implemented |
| Manual replay | no admin endpoint |

```mermaid
sequenceDiagram
    participant Reg as Registration TX
    participant Bus as Spring events
    participant Pool as notificationExecutor
    participant Try as RetryExecutor
    Reg->>Bus: publish before commit
    Note over Bus: held until AFTER_COMMIT
    Bus->>Pool: dispatch or CallerRuns
    Pool->>Try: notification-creation
    Try-->>Pool: success or last exception
```
