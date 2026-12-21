# 16 — Current-state diagrams

Only components found in the repository. Unused config server and Eureka are shown as unused, not as part of the running request path.

## C4 system context

```mermaid
flowchart TB
    Customer[Customer]
    Admin[Administrator]
    App[Online Bookstore API]
    Paystack[Paystack]
    Customer --> App
    Admin --> App
    App --> Paystack
```

## C4 container

```mermaid
flowchart LR
    Client[HTTP client]
    App[Spring Boot monolith]
    MySQL[(MySQL)]
    Redis[(Redis prod blacklist)]
    Pay[Paystack]
    Prom[Prometheus optional]
    Client --> App
    App --> MySQL
    App --> Redis
    App --> Pay
    Prom --> App
```

## C4 component

```mermaid
flowchart TB
    subgraph http [HTTP]
        Auth[AuthController]
        Books[BookController]
        Cart[CartController]
        Orders[OrderController]
        PayC[PaymentController]
        Admin[Admin controllers]
        Note[NotificationController]
    end
    subgraph domain [Services]
        US[UserService]
        BS[BookServiceImpl]
        CS[CartServiceImpl]
        OS[OrderServiceImpl]
        PS[PaymentServiceImpl]
        NS[NotificationService]
    end
    Auth --> US
    Books --> BS
    Cart --> CS
    Orders --> OS
    PayC --> PS
    Admin --> OS
    Admin --> PS
    Note --> NS
    US --> Ev[UserRegisteredEvent]
    Ev --> NS
    PS --> OS
    PS --> Prov[PaymentProvider]
```

## Registration sequence

See [03-end-to-end-workflows.md](03-end-to-end-workflows.md). Summary:

```mermaid
sequenceDiagram
    participant Client
    participant UserService
    participant MySQL
    participant Listener
    Client->>UserService: register
    UserService->>MySQL: user and cart
    UserService-->>Client: 201 after commit
    Listener->>MySQL: welcome REQUIRES_NEW
```

## Authentication

```mermaid
sequenceDiagram
    participant Client
    participant UserService
    participant Lock as AccountLockService
    participant AM as AuthenticationManager
    Client->>UserService: login
    UserService->>Lock: checkNotLocked
    UserService->>AM: authenticate
    UserService->>Lock: registerSuccess
    UserService-->>Client: JWT and refresh token
```

## Refresh and logout

```mermaid
sequenceDiagram
    participant Client
    participant UserService
    participant Tokens as RefreshTokenService
    participant Blacklist
    Client->>UserService: refresh
    UserService->>Tokens: rotate
    UserService-->>Client: new pair
    Client->>UserService: logout
    UserService->>Blacklist: jti
    UserService->>Tokens: delete refresh
```

## Cart

```mermaid
sequenceDiagram
    participant Client
    participant CartService
    participant MySQL
    Client->>CartService: addItem
    CartService->>MySQL: read stock, upsert line
    CartService-->>Client: cart
```

## Checkout and inventory lock

```mermaid
sequenceDiagram
    participant Client
    participant OrderService
    participant MySQL
    Client->>OrderService: checkout
    OrderService->>MySQL: FOR UPDATE books sorted by id
    OrderService->>MySQL: order, items, stock, clear cart
    OrderService-->>Client: PENDING_PAYMENT
```

## Payment intent and webhook

```mermaid
sequenceDiagram
    participant Client
    participant PaymentService
    participant Provider
    participant OrderService
    Client->>PaymentService: intent
    PaymentService->>Provider: createIntent inside TX
    Provider-->>Client: authorization URL
    Provider->>PaymentService: webhook
    PaymentService->>Provider: confirmPayment
    PaymentService->>OrderService: markPaid
```

## Reconciliation

There is no reconciliation job. The current substitute is client verify plus unpaid expiration:

```mermaid
sequenceDiagram
    participant Job as UnpaidOrderExpirationJob
    participant PaymentService
    participant OrderService
    Job->>PaymentService: expireStalePendingOrders
    PaymentService->>OrderService: cancelUnpaid
    Note over OrderService: restores stock, no provider call
```

## Order and payment state

```mermaid
stateDiagram-v2
    [*] --> PENDING_PAYMENT
    PENDING_PAYMENT --> CONFIRMED
    PENDING_PAYMENT --> PAYMENT_FAILED
    PENDING_PAYMENT --> CANCELLED
    PAYMENT_FAILED --> PENDING_PAYMENT
    CONFIRMED --> SHIPPED
    SHIPPED --> DELIVERED
    CONFIRMED --> CANCELLED
```

```mermaid
stateDiagram-v2
    [*] --> INITIATED
    INITIATED --> REQUIRES_ACTION
    REQUIRES_ACTION --> SUCCEEDED
    REQUIRES_ACTION --> FAILED
    SUCCEEDED --> REFUNDED
```

## Notification and retry

```mermaid
sequenceDiagram
    participant Listener
    participant Retry as RetryExecutor
    participant Policy as NotificationRetryPolicy
    participant Attempt as WelcomeNotificationAttempt
    Listener->>Retry: executeVoid
    Retry->>Attempt: create
    alt CannotAcquireLockException
        Retry->>Policy: shouldRetry
        Policy-->>Retry: true up to 3
    else other failure
        Policy-->>Retry: false
    end
```

## Transaction sketch

```mermaid
flowchart TB
    Reg[Register TX: user plus cart]
    Note[REQUIRES_NEW welcome]
    CartTX[Cart TX]
    Check[Checkout TX: stock and order]
    Intent[Intent TX includes Paystack]
    Hook[Webhook TX includes confirm]
    Reg --> Note
    Check --> Intent
    Intent --> Hook
```

## Trust boundary

```mermaid
flowchart LR
    Internet[Internet]
    Webhook[Public webhook]
    JWT[Authenticated API]
    Admin[Admin API]
    Internet --> Webhook
    Internet --> JWT
    JWT --> Admin
    Webhook --> ProviderCheck[Signature check]
```

## Monitoring

```mermaid
flowchart LR
    App[Actuator prometheus]
    Prom[Prometheus]
    Graf[Grafana]
    App --> Prom --> Graf
```

## Deployment

```mermaid
flowchart LR
    Dev[Compose: MySQL Redis App Prometheus Grafana]
    CI[GitHub Actions mvn verify]
    TF[Terraform staging source]
    CI --> Image[Container image when built]
    TF -.-> Image
```

The dotted line means the Terraform source expects an image variable. The workflow does not deploy while `DEPLOY_TO_AWS` is false.

## Service dependency

```mermaid
flowchart TB
    UserService --> AccountLock
    UserService --> RefreshTokens
    UserService --> CartRepository
    PaymentService --> OrderService
    PaymentService --> PaymentProvider
    OrderService --> BookRepository
    Listener --> RetryExecutor
    Listener --> WelcomeAttempt
    WelcomeAttempt --> NotificationService
```

## Failure propagation

```mermaid
flowchart TB
    PayFail[Paystack timeout during intent]
    PayFail --> TX[Local payment insert rolls back if the exception escapes]
    PayFail --> Unknown[If Paystack committed and the response was lost, local row is absent]
    Exp[Expiration]
    Exp --> Cancel[Order CANCELLED and stock restored]
    Cancel --> Stuck[markPaid then refuses CANCELLED]
    NoteFail[Welcome retry exhausted]
    NoteFail --> UserOk[User and cart remain]
```
