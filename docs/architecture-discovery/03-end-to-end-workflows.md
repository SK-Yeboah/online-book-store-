# 03 — End-to-end workflows

The HTTP thread runs the controller and the service transaction unless noted. The only application event is handled on `notificationExecutor` after commit.

## Workflow A — Registration

`AuthController.register` calls `UserService.register`. Bean validation runs first. Username and email are trimmed and lower-cased. Existing username or email is rejected. The password is BCrypt-hashed. `saveAndFlush` writes the user. An empty `Cart` is saved. `UserRegisteredEvent(userId)` is published on that thread. The transaction commits. `NotificationEventListener` then runs on the notification pool, calls `RetryExecutor`, and `WelcomeNotificationAttempt.create` inserts the welcome row in `REQUIRES_NEW`.

Validation returns 400. A duplicate returns 409. A cart failure rolls back the user because both writes share `UserService.register`. A notification failure does not. If the process dies after commit and before the listener runs, the event is lost. There is no outbox.

`UserService` uses `jakarta.transaction.Transactional`. Spring still starts a transaction for that annotation, which is why after-commit tests pass. It is a different import from every other service.

```mermaid
sequenceDiagram
    participant C as Client
    participant A as AuthController
    participant U as UserService
    participant DB as MySQL
    participant L as NotificationEventListener
    participant R as RetryExecutor
    participant W as WelcomeNotificationAttempt
    C->>A: POST /api/auth/register
    A->>U: register
    U->>DB: insert user, insert cart
    U->>U: publish UserRegisteredEvent
    U-->>C: 201 after commit
    Note over L: AFTER_COMMIT, notificationExecutor
    L->>R: executeVoid notification-creation
    R->>W: create REQUIRES_NEW
    W->>DB: insert welcome notification
```

## Workflow B — Login

`checkNotLocked` reads the lock row. `AuthenticationManager` loads the user and checks BCrypt. On success, `registerSuccess` clears failures and `createRefreshToken` inserts a row. The access JWT is signed in memory. On a bad password, `registeredFailure` increments the locked row and may throw `AccountLockedException`. Those exceptions are `noRollbackFor` on the lock service so the counter commits.

`login` itself is not transactional. Lock updates and the refresh insert are separate transactions. A crash after a successful password check and before the refresh insert returns no token. A crash after the refresh insert and before the HTTP write can leave an unused refresh token until expiry or the hourly cleanup.

```mermaid
sequenceDiagram
    participant C as Client
    participant U as UserService
    participant L as AccountLockService
    participant AM as AuthenticationManager
    participant RT as RefreshTokenService
    C->>U: login
    U->>L: checkNotLocked
    U->>AM: authenticate
    alt bad password
        U->>L: registeredFailure
        U-->>C: 401
    else success
        U->>L: registerSuccess
        U->>RT: createRefreshToken
        U-->>C: access JWT and refresh token
    end
```

## Workflow C — Refresh and logout

Refresh validates the opaque token, then rotation marks the old row used and inserts a new one. Presenting a used token revokes that user's refresh tokens. The new access JWT is signed from the user loaded inside the rotation transaction (`UserService` lines 134–136).

Logout blacklists the access `jti` for the remaining TTL and deletes one refresh row. Logout-all blacklists only the presented access token and deletes every refresh row. Other devices keep a valid access token until it expires.

```mermaid
sequenceDiagram
    participant C as Client
    participant U as UserService
    participant RT as RefreshTokenService
    participant BL as TokenBlacklist
    C->>U: POST /api/auth/refresh
    U->>RT: validate then rotate
    RT-->>U: new refresh row
    U-->>C: new access JWT
    C->>U: POST /api/auth/logout
    U->>BL: blacklist jti
    U->>RT: revoke one token
```

## Workflow D — Browse books

`GET /api/books` is public. `BookServiceImpl.findAll` is read-only and calls `BookRepository.findByFilters`. Pagination is Spring `Pageable`. There is no cache and no stock reservation. By-id and by-ISBN loads are single rows.

```mermaid
sequenceDiagram
    participant C as Client
    participant B as BookController
    participant S as BookServiceImpl
    participant DB as MySQL
    C->>B: GET /api/books
    B->>S: findAll
    S->>DB: findByFilters page
    S-->>C: PagedResponse
```

## Workflow E — Cart

The caller is authenticated. `getOrCreateCart` loads or inserts the cart. Add merges quantity. Update replaces it. Both compare quantity to current stock without a lock. Remove and clear delete item rows. The cart row remains. `CartResponse` prices come from the live book price, not a snapshot.

```mermaid
sequenceDiagram
    participant C as Client
    participant CT as CartController
    participant S as CartServiceImpl
    participant DB as MySQL
    C->>CT: POST /api/cart/items
    CT->>S: addItem
    S->>DB: lock-free stock read
    S->>DB: insert or update cart_items
    S-->>C: CartResponse
```

## Workflow F — Checkout

One Spring transaction. Load the cart and items with books. Sort by book id. `findByIdForUpdate` each book. Reject insufficient stock. Sum `price * quantity`. Insert the order as `PENDING_PAYMENT`. Insert items at that price. Decrement stock. Delete cart items. Commit. There is no payment call and no `payments` row.

The cart contents are gone after commit. Compensation is a later cancel, payment failure, or expiration, which restores stock and does not rebuild the cart. A failure before commit rolls stock, order, and cart deletion back together. After commit, stock is held until create-intent or expiration.

```mermaid
sequenceDiagram
    participant C as Client
    participant O as OrderServiceImpl
    participant DB as MySQL
    C->>O: POST /api/orders/checkout
    O->>DB: SELECT books FOR UPDATE in id order
    O->>DB: insert order, items, decrement stock, delete cart items
    O-->>C: 201 PENDING_PAYMENT
```

## Workflow G — Payment

Create intent requires an idempotency key. The same key returns the existing payment. A `PAYMENT_FAILED` order is reopened, which locks books and decrements stock again, then set to `PENDING_PAYMENT`. An active `INITIATED` or `REQUIRES_ACTION` payment is returned and the new key is ignored. Otherwise a payment row is inserted and `provider.createIntent` runs before commit. A Paystack error that throws rolls the insert back. A timeout after Paystack accepted the charge and before commit leaves a provider charge with no local row. `PaymentVerificationRetryPolicy` is not used.

Webhook is public. The provider verifies the signature. Unknown events are ignored. The payment is loaded by reference. A terminal payment is returned unchanged. A success command must also pass `confirmPayment` before `applySuccess`. Failure marks the payment failed, restores stock, and sets `PAYMENT_FAILED`.

Verify is owner-only. A non-terminal payment calls `confirmPayment` and then the success path. A negative confirm is 409 and does not change status.

Refund calls the provider inside the transaction, then sets `REFUNDED` and cancels the order, which restores stock. Provider success followed by a local rollback is an inconsistent refund.

```mermaid
sequenceDiagram
    participant C as Client
    participant P as PaymentServiceImpl
    participant Pay as PaymentProvider
    participant O as OrderService
    C->>P: POST /intent
    P->>Pay: createIntent inside the transaction
    P-->>C: authorization URL
    Pay->>P: POST /webhook/{provider}
    P->>Pay: confirmPayment
    P->>O: markPaid
```

## Workflow H — Order lifecycle

Checkout creates `PENDING_PAYMENT`. `PENDING` is in the enum and the admin map and is not what checkout writes. Stock leaves at checkout and at reopen. Stock returns on payment failure, unpaid expiry, admin cancel, and refund cancel. `markPaid` does not change stock. Shipping and delivery do not change stock.

```mermaid
stateDiagram-v2
    [*] --> PENDING_PAYMENT: checkout
    PENDING_PAYMENT --> CONFIRMED: markPaid
    PENDING_PAYMENT --> PAYMENT_FAILED: webhook or confirm failure
    PENDING_PAYMENT --> CANCELLED: admin or expiration
    PAYMENT_FAILED --> PENDING_PAYMENT: reopenForPayment
    PAYMENT_FAILED --> CANCELLED: admin
    CONFIRMED --> SHIPPED: admin
    CONFIRMED --> CANCELLED: admin or refund
    SHIPPED --> DELIVERED: admin
    SHIPPED --> CANCELLED: admin
```

## Workflow I — Notifications

Only `UserRegisteredEvent` is published. The listener is `@Async("notificationExecutor")` and `@TransactionalEventListener(AFTER_COMMIT)`. The policy name is `notification-creation`. The attempt transaction is `REQUIRES_NEW`. Inbox reads use the principal's user id. `PUT /{notificationId}/read` calls `markAsRead(userId, notificationId)`. `PATCH /{id}/read` calls `markAsRead(id, userId)`, which is reversed (`NotificationController` lines 71–79 and 96–107).

```mermaid
sequenceDiagram
    participant U as UserService
    participant L as NotificationEventListener
    participant R as RetryExecutor
    participant W as WelcomeNotificationAttempt
    participant N as NotificationService
    U->>U: commit registration
    U-->>L: UserRegisteredEvent after commit
    L->>R: executeVoid
    R->>W: create
    W->>N: createNotification WELCOME
```

## Workflow J — Schedules

Refresh-token cleanup is hourly. Unpaid expiration uses a fixed delay, default 5 minutes, TTL default 45 minutes, batch 50. Executor gauges run every 5 seconds. Expiration does not call the provider. `cancelUnpaid` is idempotent once the order is `CANCELLED`. Two nodes can both observe `PENDING_PAYMENT` before either commits.

External calls inside transactions are Paystack create, confirm, and refund. There is no email and no broker.

Checkout plus payment is consistent only if payment completes or expiration releases stock. Money can be captured at Paystack after local expiration because the job does not void the provider payment. `markPaid` then rejects a `CANCELLED` order (`OrderServiceImpl` lines 176–181).
