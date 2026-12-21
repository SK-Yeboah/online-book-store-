# 17 — Future-state diagrams

Everything in this file is a proposal. None of it is implemented.

## Target still a modular monolith

```mermaid
flowchart LR
    Client --> API[Bookstore API]
    API --> MySQL[(MySQL)]
    API --> Redis[(Redis blacklist)]
    API --> Pay[Paystack]
    API --> Inbox[In-app inbox]
    Client --> WS[WebSocket gateway later]
    WS --> API
```

WebSocket is a later MVP on the same process, not a new service. Auth0 is a separate identity provider in front of, or instead of, local passwords. It is not required for the WebSocket MVP if the existing JWT is checked on the handshake.

## Notification MVP

```mermaid
sequenceDiagram
    participant Order as Order or payment TX
    participant Outbox as notification row or outbox
    participant Worker as Async notifier
    participant WS as WebSocket session
    participant Inbox as notifications table
    Order->>Outbox: insert event after business commit
    Worker->>Inbox: idempotent insert by reference
    Worker->>WS: push if a session exists
```

## Payment outside the transaction

```mermaid
sequenceDiagram
    participant API
    participant DB
    participant Pay as Paystack
    API->>DB: commit INITIATED payment
    API->>Pay: create or confirm
    API->>DB: new TX updates status
    Note over API: ambiguous timeout stays INITIATED for reconciliation
```

## Identity later

```mermaid
flowchart LR
    User --> Auth0[Auth0 or OIDC]
    Auth0 --> API[API validates JWT]
    API --> LocalUser[local user row linked by subject]
```

## Explicitly not the next step

Do not split catalogue, orders, and payments into services until the payment ambiguity and stock compensation rules are stable. A saga across three databases would copy today's checkout transaction and add failure modes the team does not yet operate.
