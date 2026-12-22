# ADR: Notification idempotency and concurrency protection

## Status

Accepted. Implemented in Phase A2.

## Context

Notification creation used an application-level duplicate check. `NotificationService` looked up an existing row by recipient, type, and reference id, then inserted. Two transactions could both miss that lookup and both insert. The lookup was also skipped when `referenceId` was null, so welcome notifications had no duplicate protection at all.

The notifications table had a primary key and a foreign key to `user`. It had no business uniqueness constraint. The `DataIntegrityViolationException` handler could not close the race: it rethrew the exception for linked notifications, and for a null reference it queried again inside the transaction that the failed insert had already marked for rollback.

`NotificationConcurrencyIntegrationTest.concurrentCreatesPersistOneNotification` observed two rows for one business occurrence.

## Decision

Uniqueness is enforced in MySQL, per recipient, with a deterministic idempotency key. Creation is one `INSERT ... ON DUPLICATE KEY UPDATE` that leaves an existing row unchanged, followed by a locking read of the winning row.

### Identifiers

| Name | Owner | Meaning |
| --- | --- | --- |
| `referenceId` | Caller | The business resource, such as an order, payment, or product. |
| `eventId` | Caller | One occurrence of a repeatable event. Not a client-supplied idempotency key. |
| `idempotencyKey` | `NotificationIdempotencyKeyGenerator` | The internal value stored and constrained. Clients cannot send it. |

### Uniqueness rules

The generator is a single exhaustive switch on `NotificationType`.

- Once per recipient: `WELCOME` → `WELCOME`. A reference id is rejected.
- Once per resource and type: `ORDER_PLACED`, `ORDER_SHIPPED`, `ORDER_DELIVERED`, `ORDER_CANCELLED`, `PAYMENT_SUCCESS` → `TYPE:referenceId`.
- Once per occurrence: `ORDER_RETURNED`, `PAYMENT_FAILED`, `PAYMENT_REFUNDED`, `STOCK_AVAILABLE`, `SECURITY_ALERT` → `TYPE:eventId`.

Category C still requires the resource id when the notification type has a reference type. The event id is not prefixed with that resource. Callers must supply an event id that is stable and unique for that recipient and notification type. If a producer only has a sequence that is unique inside one resource, it has to put the resource into the event id before calling.

The same inputs always produce the same key. The generator does not use random UUIDs, timestamps, titles, messages, or email addresses.

Keys are rejected when they exceed 300 characters. The longest category B key is the type name, a colon, and a reference id of at most 255 characters, which fits the column.

### Database constraint

`V10__add_notification_idempotency_key.sql` adds `idempotency_key VARCHAR(300)` with collation `utf8mb4_bin`, backfills it, makes it `NOT NULL`, and adds:

```sql
ALTER TABLE notifications
ADD CONSTRAINT uk_notification_recipient_idempotency
UNIQUE (recipient_id, idempotency_key);
```

The key is not unique by itself. Two recipients may share a key. `utf8mb4_bin` keeps `order-a` and `order-A` distinct. The default MySQL 8 collation is case-insensitive and would have collapsed them. The index fits InnoDB's limit: 8 bytes for the recipient id plus 300 times 4 bytes for `utf8mb4` is under 3072 bytes.

The only unique key besides the primary key is this composite key. `ON DUPLICATE KEY UPDATE id = id` therefore cannot hide a foreign-key failure or any other constraint. Those exceptions propagate. `INSERT IGNORE` and `REPLACE INTO` are not used.

### Insert and read

`NotificationRepositoryImpl` inserts with `UTC_TIMESTAMP(6)` for both audit columns because a native insert skips `@PrePersist`. The duplicate branch assigns `id = id` and does not change the title, message, `read_at`, `created_at`, or `updated_at`. It does not mark a read notification unread.

MySQL's JDBC driver enables `CLIENT_FOUND_ROWS`, so `Statement.getUpdateCount()` can report a no-op duplicate and a fresh insert as the same value. The repository reads `ROW_COUNT()` instead. That server function returns 1 for an insert and 0 when the duplicate update changes nothing. The service keeps that distinction for a future WebSocket publisher and still returns only `NotificationResponse`. The response does not expose the idempotency key.

The following lookup loads by recipient and idempotency key. It is not a second `FOR UPDATE`. The insert statement is already a current read: the loser waits on the unique index, then applies the no-op update. InnoDB takes the transaction's consistent snapshot at the first plain select, which is this lookup, so it sees the row the duplicate-key statement just resolved. A second locking read held that row longer and deadlocked the winning insert against the transactions still waiting on the same gap.

### Transaction boundary

Validation and key generation happen before the database work. The insert and lookup run inside a `TransactionTemplate` with the default `REQUIRED` propagation, so they join a caller transaction. An outer rollback removes the insert. This is covered by `rolledBackCreateDoesNotPersist`.

Two inserts of the same unique key can still deadlock before either statement reaches `ON DUPLICATE KEY UPDATE`. The victim's transaction is aborted, so retrying inside that transaction cannot succeed. `createNotification` retries the whole template up to fifteen times when it catches `CannotAcquireLockException`, with a short jittered pause so the victims do not all re-enter the same gap together. There is no JVM lock or distributed lock. Any other database exception, including an unrelated integrity failure, is thrown on the first attempt.

`WelcomeNotificationAttempt` still uses `REQUIRES_NEW`. A welcome deadlock inside that transaction marks it rollback-only, and the existing notification retry executor starts another attempt. Registration itself stays committed because the listener runs after commit.

### Migration and existing rows

The migration is idempotent. Each DDL statement commits immediately in MySQL, so a later failure can leave the column in place. Re-running the script checks `information_schema` and skips work that is already done. If Flyway recorded a failed version, repair it and migrate again.

Backfill uses the same rules where the historical identity exists:

- `WELCOME` → `WELCOME`
- category B with a non-blank reference → `TYPE:referenceId`
- every other existing row, including repeatable events whose original event id was never stored → `LEGACY:{id}`

`LEGACY:{id}` is stable and unique. The migration does not delete those rows.

If two historical welcomes, or two category B rows with the same recipient and reference, would share a key, `ADD CONSTRAINT` fails with MySQL error 1062. The script's comment has the diagnostic query. A person then assigns the extra rows a distinct `LEGACY:{id}` key and reruns the remaining statements. The migration does not choose which duplicate to keep.

### Alternatives considered

- Keep the check-then-insert and catch the constraint violation. The failed statement aborts the transaction, so the recovery query is not reliable, and there was no constraint to catch.
- A unique key on `(recipient_id, type, reference_id)`. Welcome and repeatable events have a null or repeated reference, so that key cannot express "once per recipient" and "once per occurrence" together.
- A globally unique idempotency key. Different recipients must be able to receive the same business notification.
- `INSERT IGNORE` or `REPLACE INTO`. The first hides unrelated errors. The second deletes the original row and can reset read state and timestamps.
- `synchronized`, a JVM lock, or Redis. Those do not hold across application instances.
- Putting `referenceId` into every category C key. That would reject the required examples (`STOCK_AVAILABLE:RESTOCK-782`, `PAYMENT_FAILED:ATTEMPT-102`) and would hide producers that reuse an event id across resources. The event id is required to be unique in the recipient and type scope instead.

### WebSocket delivery

This phase does not publish notifications. `ROW_COUNT()` already tells the service whether this call inserted the row. A later publisher should send only when that value is 1. A replay, a retry, and the losing concurrent caller observe 0 and must not emit a second event. The original title, message, read state, and timestamps remain the source of truth for that event.

## Test evidence

`./mvnw clean test` executed 353 tests: 0 failures, 0 errors, 0 skipped. That includes 36 key-generator tests, 37 notification entity tests, and 47 notification service tests. `NotificationConcurrencyIntegrationTest` (13 tests) also passed on five separate runs before that suite.

MySQL Testcontainers tests cover two and ten concurrent creators, welcome reuse, distinct recipients, types, references, and letter case, multiple and replayed stock and security events, replay of a read notification, a foreign-key failure, and rollback. A fixture table runs the backfill against welcome, linked, repeatable, and duplicate historical rows and checks that the duplicate welcome fails the unique constraint without deleting rows. The migrated application schema is case-sensitive, non-null, and uniquely constrained. The notification HTTP tests and the welcome retry tests were run against the same database.

## Consequences and limitations

- A category C event id that is only unique inside one resource can collapse two resources into one notification. Producers have to embed the resource when that is true.
- `LEGACY:{id}` rows will not match a newly generated category C key. Replaying a historical repeatable event can insert a second notification. That preserves the old rows instead of guessing an event id that was never stored.
- Historical duplicate welcomes and duplicate category B rows stop the migration until someone assigns distinct keys. The script does not delete them.
- The fifteen lock retries pause only a few milliseconds between attempts. A lock-wait timeout, rather than a deadlock, can still surface if the winner holds the row longer than `innodb_lock_wait_timeout`.
- The public method is no longer annotated `@Transactional`. The insert and lookup still commit or roll back together, and they join an existing transaction through `TransactionTemplate`.
