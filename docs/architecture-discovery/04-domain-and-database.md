# 04 — Domain model and database

Schema source: Flyway `V1`–`V9` under `src/main/resources/db/migration`. Hibernate `ddl-auto=validate`. Timestamps on `BaseEntity` are `Instant`. JDBC timezone is UTC.

## Tables

| Table | Entity | PK | Notes |
|---|---|---|---|
| `user` | `User` | `id` | unique username, unique email, role string |
| `books` | `Book` | `id` | unique ISBN, indexes on category and author, stock integer, price double |
| `carts` | `Cart` | `id` | FK user `ON DELETE CASCADE`. Index on user id. No unique user id in `V4` |
| `cart_items` | `CartItem` | `id` | FKs cart and book cascade. No unique `(cart_id, book_id)` in `V4` |
| `orders` | `Order` | `id` | FK user restrict. Indexes user id and status. Money is `DOUBLE` |
| `order_items` | `OrderItem` | `id` | FK order cascade, book restrict. Snapshot price |
| `payments` | `Payment` | `id` | unique idempotency key. FK order restrict. `V8` adds authorization URL |
| `refresh_tokens` | `RefreshToken` | `id` | unique token. FK user cascade |
| `login_attempts` | `LoginAttempt` | `id` | unique username |
| `notifications` | `Notification` | `id` | FK user. Index recipient id. No unique business key (`V9`) |

`V6` fixes the order status column type. `V7` widens the status enum for payment states.

## Relationships

```mermaid
erDiagram
    USER ||--o| CART : owns
    USER ||--o{ ORDER : places
    USER ||--o{ REFRESH_TOKEN : has
    USER ||--o{ NOTIFICATION : receives
    CART ||--o{ CART_ITEM : contains
    BOOK ||--o{ CART_ITEM : referenced
    ORDER ||--|{ ORDER_ITEM : contains
    BOOK ||--o{ ORDER_ITEM : snapshotted
    ORDER ||--o{ PAYMENT : paid_by
    USER ||--o| LOGIN_ATTEMPT : keyed_by_username
```

Login attempts are not a foreign key to `user`. They key on the username string, so a lock row can exist for a name that is not a user.

Cardinality of cart to user is intended to be one cart. The migration does not declare `UNIQUE(user_id)`. `getOrCreateCart` can insert a second cart if two requests race.

`cart_items` has no unique `(cart_id, book_id)`. `addItem` checks then inserts. Two concurrent adds can create two rows for the same book.

## Fetching

User on order, cart, and payment is `LAZY`. Cart and order item queries that need books use explicit `JOIN FETCH` (`findByCartIdWithBooks`, `findByOrderIdWithBooks`). `open-in-view` is false, so a lazy touch outside a transaction fails. `UserService.refresh` documents that and reads the user from the rotated token loaded inside the transaction.

## Locking

`BookRepository.findByIdForUpdate` and `LoginAttemptRepository` use `PESSIMISTIC_WRITE`. No `@Version` optimistic lock was found. Lost updates are possible on book catalogue `update`, which sets stock without the write lock, and on notification `markAsRead`, which uses dirty checking without a row lock.

## Invariants enforced in the database

- Unique user username and email, book ISBN, payment idempotency key, refresh token value, login-attempt username.
- FKs as listed. Order and payment deletes are restricted by user or order. Deleting a user fails if orders, payments, or notifications remain. Carts, cart items, and refresh tokens cascade.

Not enforced: one cart per user, one cart row per book, one notification per recipient/type/reference, non-negative stock, order total equals sum of lines.

## Money and time

Prices and totals are `Double` / SQL double. That is a correctness risk for currency. Notification and entity timestamps are `Instant`. Payment currency defaults to `GHS` in dev and prod properties. The entity field default string is `USD` (`Payment` line 44) and is overwritten by `payment.currency` when the service constructs the row.

## Lifecycle

- User: insert at register. No delete API.
- Cart: insert at register. Items replaced during shopping and deleted at checkout. Cart row remains.
- Order: insert at checkout as `PENDING_PAYMENT`. Terminal `CANCELLED` or `DELIVERED` (delivered has no further transition).
- Payment: insert at intent as `INITIATED`, then `REQUIRES_ACTION`. Terminal `SUCCEEDED`, `FAILED`, `CANCELLED`, `REFUNDED`.
- Notification: insert by `NotificationService.createNotification`. Read state is `readAt`.
- Refresh token: insert, mark used, or delete.
- Login attempt: upsert under lock.

```mermaid
stateDiagram-v2
    [*] --> INITIATED: createIntent insert
    INITIATED --> REQUIRES_ACTION: provider returns URL
    REQUIRES_ACTION --> SUCCEEDED: webhook or verify
    REQUIRES_ACTION --> FAILED: webhook failure
    SUCCEEDED --> REFUNDED: admin refund
    FAILED --> [*]
    CANCELLED --> [*]
    REFUNDED --> [*]
```

`CANCELLED` exists on the payment enum. This assessment did not find a service method that sets it. Expiration cancels the order, not the payment row. Uncertainty: a stale `REQUIRES_ACTION` payment can remain after the order is `CANCELLED`.

## N+1 and performance

List endpoints map orders with `toOrderResponse`, which queries items per order (`OrderServiceImpl` lines 274–276). An order page is one query plus one item query per order. Book search uses `LIKE '%term%'` on title, author, and ISBN, which will not use a normal btree index for the leading wildcard. Checkout holds write locks on every book in the cart until commit, including the time spent inserting rows. It does not call the network. Payment create does.

## Ownership matrix

| Table | Writer | Reader |
|---|---|---|
| user, carts | `UserService.register` | auth, cart |
| cart_items | `CartServiceImpl`, checkout delete | cart, checkout |
| books | `BookServiceImpl`, checkout, restore | catalogue, cart, checkout |
| orders, order_items | `OrderServiceImpl` | orders, payments |
| payments | `PaymentServiceImpl` | payments, admin |
| refresh_tokens | `RefreshTokenServiceImpl` | login, refresh, logout |
| login_attempts | `AccountLockServiceImp` | login |
| notifications | `NotificationService` | notification API |
