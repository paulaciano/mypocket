# Documentation

This page is MyPocket in one read: what it does, how it is built and what it guarantees. Each section
links to the document with the details.

## What it is

MyPocket is the backend core of a digital wallet, API-only. Customers hold money in one wallet per
currency (ARS and USD), receive money from outside, send it instantly to other customers and withdraw
it to an external account. Every movement is an immutable, balanced accounting entry.
→ [Vision and scope](01-vision-and-scope.md)

| Actor | Talks to the platform through |
|---|---|
| Customer | REST + JWT: register, see wallets and history, transfer, withdraw, close a wallet |
| Administrator | REST + JWT: restrict and reactivate wallets, see closed wallets, open replacements |
| Payment provider (simulated) | Signed webhooks: incoming funds and withdrawal outcomes. The platform calls it to request payouts |
| Fraud detector (internal service) | Kafka events only |

## Architecture

```mermaid
flowchart LR
    C([Customer / Admin]) -->|REST + JWT| WC
    P([Payment provider<br/>simulated]) -->|signed webhooks| WC
    WC -->|payout requests<br/>and cancellations| P
    subgraph Platform
        WC[wallet-core] -->|SQL| PG[(PostgreSQL)]
        WC -->|TransferCompleted| K[(Kafka)]
        K --> FD[fraud-detector]
        FD -->|FraudAlertTriggered| K
        K -->|restrict wallet| WC
        PR[Prometheus + Grafana] -->|scrape| WC
        PR -->|scrape| FD
    end
```

- **wallet-core** owns all the money: users, wallets, ledger, cash-in, transfers, cash-out.
- **fraud-detector** is a separate service with no database. It reads transfer events and asks for a
  wallet to be restricted. The two services share no code and no database and talk only through Kafka,
  so either can be replaced ([ADR-0002](adr/0002-services-communicate-only-through-kafka.md)).
- **Prometheus + Grafana** collect technical and business metrics from both services.
- The whole platform starts with `docker compose up`.

Stack: Java 25, Spring Boot 4, PostgreSQL + Flyway, Kafka, Testcontainers, Docker Compose
([ADR-0001](adr/0001-technology-stack.md)). → [Architecture](02-architecture.md)

### Inside wallet-core

A modular monolith organized by feature. Each feature owns its tables; the arrows show which
features use which.

```mermaid
flowchart TD
    cashin --> ledger
    transfer --> ledger
    cashout --> ledger
    cashin --> wallet
    transfer --> wallet
    cashout --> wallet
    transfer --> idempotency
    cashout --> idempotency
    cashin --> rejection
    transfer --> rejection
    cashout --> rejection
    ledger --> wallet
    user --> wallet
```

| Feature | Owns |
|---|---|
| `user` | Registration, login, roles. The only place with personal data (email, password hash) |
| `wallet` | Wallets, account numbers, status and its history |
| `ledger` | Transactions, entries and balances: the only writer of money |
| `cashin`, `transfer`, `cashout` | The three money operations; `cashout` also talks to the payment provider |
| `idempotency` | Stored responses of repeated customer requests |
| `rejection` | Audit record of operations rejected by a business rule |

Every feature also uses `shared` (money, errors, security, clock).

## Money: a double-entry ledger

Every operation is one transaction with a debit and a credit of the same amount. Money entering,
leaving or waiting to leave the platform is booked against two **system wallets** per currency, so the
sum of all balances is always zero and every cent can be traced.
([ADR-0003](adr/0003-double-entry-ledger.md))

```mermaid
flowchart LR
    EXT[(EXTERNAL<br/>outside world)]
    A[Customer wallet A]
    B[Customer wallet B]
    TR[(WITHDRAWALS_IN_TRANSIT)]
    EXT -->|cash-in| A
    A -->|transfer| B
    A -->|withdrawal requested| TR
    TR -->|completed| EXT
    TR -->|failed: money returns| A
```

- Entries are never updated or deleted, not even in the database: a correction is a new transaction.
- Customer wallets keep their balance in a column, updated together with the entries; a test checks it
  always equals the sum of the entries. It can never go negative.
- Amounts are exact decimals with 2 digits, sent as JSON strings ([ADR-0009](adr/0009-money-representation.md)).

→ [Domain model and business rules](03-domain-model.md)

## The three money operations

| Operation | Started by | Answer | Protection against repeats |
|---|---|---|---|
| **Cash-in** | Provider webhook naming an account number | `201`, or `200` with the original result | Provider reference: applied once |
| **Transfer** | Customer, from a wallet to an account number of the same currency | `201`, instant and atomic | `Idempotency-Key` header |
| **Withdrawal** | Customer, to an external account | `202 PENDING`, the money is reserved at once | `Idempotency-Key` header |

### A transfer, step by step

```mermaid
sequenceDiagram
    participant C as Customer
    participant API as wallet-core
    participant DB as PostgreSQL
    C->>API: POST /transfers (Idempotency-Key)
    API->>DB: BEGIN
    API->>DB: save the key (a repeat waits, then gets the original answer)
    API->>DB: lock both wallets, always in id order
    API->>DB: check status, balance and limit
    API->>DB: insert transaction + entries, update both balances
    API->>DB: store the response with the key
    API->>DB: write TransferCompleted to the outbox
    API->>DB: COMMIT
    API-->>C: 201 Created
```

Locking in a fixed order means two opposite transfers between the same wallets never deadlock, and
nothing can change a balance between the check and the update
([ADR-0004](adr/0004-pessimistic-locking-in-deterministic-order.md),
[ADR-0005](adr/0005-idempotency-in-postgresql.md)). The event is written in the same transaction
as the money, so it is published if and only if the transfer happened
([ADR-0006](adr/0006-transactional-outbox.md)).

### A withdrawal, until it is settled

The provider is asked to pay out right after the withdrawal is stored, never inside the customer's
request. Money returns to the wallet only when the provider says it failed or confirms it cancelled
the payout, so it can never both leave and come back.
([ADR-0011](adr/0011-payout-requests-with-retries-and-confirmed-cancellation.md))

```mermaid
stateDiagram-v2
    direction LR
    [*] --> PENDING: customer withdraws,<br/>money to IN_TRANSIT
    state PENDING {
        [*] --> ToRequest
        ToRequest --> Requested: provider accepts
        ToRequest --> ToRequest: call failed, retry with backoff
        ToRequest --> Cancelling: not delivered in 6 h
        Requested --> Cancelling: not settled in 24 h
        Cancelling --> Cancelling: in progress or no answer,<br/>ask again in 15 min
    }
    PENDING --> COMPLETED: webhook COMPLETED<br/>or provider reports it paid
    PENDING --> FAILED: webhook FAILED<br/>or cancellation confirmed
    COMPLETED --> [*]: money to EXTERNAL
    FAILED --> [*]: money back to the wallet
```

Pending steps are stored with the withdrawal and survive a restart. Per-operation and daily limits
apply per currency.

## Events and fraud detection

```mermaid
sequenceDiagram
    participant DB as wallet-core DB
    participant R as Outbox relay
    participant K as Kafka
    participant F as fraud-detector
    participant W as wallet-core
    Note over R: right after the transfer commits
    R->>DB: read unpublished events
    R->>K: publish TransferCompleted
    R->>DB: mark published
    K->>F: TransferCompleted
    Note over F: counts the sender's transfers<br/>in a 60-second window
    F->>K: FraudAlertTriggered (more than 10)
    K->>W: FraudAlertTriggered
    Note over W: restricts the wallet:<br/>debits blocked
```

- Events are published at least once and in order per wallet; consumers ignore repeats by event id.
- If Kafka is down, transfers go on: their events wait in the outbox and go out when it is back.
- The detector counts each wallet's transfers by the time they happened, keeps its windows in memory
  and raises one alert per wallet per window.
- An alert only makes a wallet more restrictive. Lifting a restriction is always an administrator's
  decision.

## Wallet lifecycle

```mermaid
stateDiagram-v2
    [*] --> ACTIVE: registration or<br/>admin replacement
    ACTIVE --> DEBIT_BLOCKED: admin / fraud alert
    ACTIVE --> FROZEN: admin / fraud alert
    DEBIT_BLOCKED --> FROZEN: admin / fraud alert
    DEBIT_BLOCKED --> ACTIVE: admin
    FROZEN --> DEBIT_BLOCKED: admin
    FROZEN --> ACTIVE: admin
    ACTIVE --> CLOSED: customer, with zero balance<br/>and no pending withdrawals
    CLOSED --> [*]
```

| Status | Receives money | Sends or withdraws |
|---|---|---|
| `ACTIVE` | yes | yes |
| `DEBIT_BLOCKED` | yes | no |
| `FROZEN` | no | no |
| `CLOSED` | no | no |

- Closing is final: the wallet disappears for the customer and only an administrator sees it.
- Its account number is never reused. An administrator can open a **replacement**: a new wallet in the
  same currency with a new number, so whoever knew the old one cannot send money to it.
- Every status change is recorded with who made it and, for an administrator or a fraud alert, why. The reason is internal.

## Security in short

- JWT valid for 15 minutes; roles `CUSTOMER` and `ADMIN` ([ADR-0007](adr/0007-self-issued-jwt.md)).
- A customer only sees their own open wallets. Anything else answers `404`, so ids cannot be probed.
- Provider webhooks are HMAC-signed with a timestamp and checked before the body is read
  ([ADR-0008](adr/0008-signed-provider-webhooks.md)).
- Personal data stays in the `user` module; everywhere else people are ids and account numbers
  ([ADR-0010](adr/0010-platform-generated-identifiers.md)).

→ [Security](05-security.md)

## All documents

1. [Vision and scope](01-vision-and-scope.md)
2. [Architecture](02-architecture.md)
3. [Domain model and business rules](03-domain-model.md)
4. [API design](04-api.md)
5. [Security](05-security.md)
6. [Quality and workflow](06-quality-and-workflow.md)
7. [Roadmap](07-roadmap.md)
8. [AI-assisted development](08-ai-assisted-development.md)

[Architecture Decision Records](adr/)
