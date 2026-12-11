# 4. API Design

REST over JSON. Base path `/api/v1`. The OpenAPI description is generated from the code. In the
development profile only, it is served at `/v3/api-docs`, with Swagger UI at `/swagger-ui.html`.

## Conventions

- **Authentication:** `Authorization: Bearer <JWT>` on every endpoint except registration, login,
  webhooks and health.
- **Amounts:** JSON strings with a dot and up to 2 decimals (`"1500.50"`), never JSON numbers, so no
  client loses precision ([ADR-0009](adr/0009-money-representation.md)). A JSON number where a string
  is expected is rejected as `MALFORMED_REQUEST`.
- **Identifiers:** UUIDs.
- **Timestamps:** ISO-8601 in UTC (`2026-11-20T15:04:05Z`).
- **Idempotency:** `Idempotency-Key` header on money-moving customer operations (rules I1–I7). A repeated request gets the original status and body with the header `Idempotent-Replayed: true`, even if the wallet was closed afterwards.
- **Pagination:** `?page=0&size=20` (`page` from 0 to 1,000,000, `size` from 1 to 100). Responses include
  `content`, `page`, `size`, `totalElements` and `totalPages`.
- **Errors:** [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) Problem Details
  (`application/problem+json`) with a stable `code` field:

```json
{
  "title": "Insufficient funds",
  "status": 422,
  "code": "INSUFFICIENT_FUNDS",
  "detail": "Wallet balance does not cover the requested amount."
}
```

| Status | When |
|---|---|
| 400 | Invalid field, path or query parameter (`VALIDATION_ERROR`, with an `errors` list of `field` and `message`) or malformed body / unknown fields / malformed path such as `//` or `..` (`MALFORMED_REQUEST`), settlement whose body names another withdrawal than its path (`WITHDRAWAL_ID_MISMATCH`) |
| 401 | Missing or invalid token (`UNAUTHORIZED`), wrong login credentials (`INVALID_CREDENTIALS`), missing, invalid or expired webhook signature (`INVALID_SIGNATURE`) |
| 403 | Authenticated but not allowed for the role: a customer calling an admin endpoint or an administrator calling a customer endpoint (`FORBIDDEN`) |
| 404 | Resource does not exist, belongs to someone else or, for a customer, is seen through a closed wallet (W10), for example `WALLET_NOT_FOUND`, `TRANSFER_NOT_FOUND`, `WITHDRAWAL_NOT_FOUND` |
| 409 | Conflicting state: email already registered (`EMAIL_ALREADY_REGISTERED`), cash-in reference already applied with other data (`CASH_IN_REFERENCE_CONFLICT`), idempotency key reused with another body or operation (`IDEMPOTENCY_KEY_REUSED`), settling an already settled withdrawal with another outcome or reference (`WITHDRAWAL_ALREADY_SETTLED`), changing the status of a closed wallet (`WALLET_CLOSED`), a replacement for a wallet that is not closed (`WALLET_NOT_CLOSED`) or whose owner already has an open wallet in that currency (`WALLET_ALREADY_OPEN`) |
| 413 | Webhook body larger than 16 KB (`PAYLOAD_TOO_LARGE`) |
| 422 | Business rule rejected the operation (`INSUFFICIENT_FUNDS`, `SAME_WALLET`, `WALLET_CANNOT_SEND`, `WALLET_CANNOT_RECEIVE`, `UNKNOWN_ACCOUNT_NUMBER`, `LIMIT_EXCEEDED`, `DAILY_LIMIT_EXCEEDED`, `CURRENCY_MISMATCH`, and closing a wallet that is not active (`WALLET_NOT_ACTIVE`), has a balance (`BALANCE_NOT_ZERO`) or has pending withdrawals (`PENDING_WITHDRAWALS`)) |
| 503 | A wallet, or a withdrawal whose payout step is talking to the provider, stayed locked longer than the lock timeout (`SERVICE_BUSY`, with `Retry-After: 1`); nothing changed and the request can be retried (L7). A request waiting for another one with the same `Idempotency-Key` gets the same answer if that one takes longer |

## Endpoints

### Authentication

| Method | Path | Description | Rules |
|---|---|---|---|
| POST | `/auth/register` | Register a customer (email and password) and open their wallets. `201` with user id, email and wallets. | U1–U3, W1, W2 |
| POST | `/auth/login` | Exchange email and password for an access token. | U4 |

```http
POST /api/v1/auth/login
{ "email": "ana@example.com", "password": "correct horse battery" }

200 OK
{ "accessToken": "eyJ...", "tokenType": "Bearer", "expiresIn": 900 }
```

```http
POST /api/v1/auth/register
{ "email": "ana@example.com", "password": "correct horse" }

201 Created
{ "userId": "…", "email": "ana@example.com",
  "wallets": [
    { "id": "…", "accountNumber": "7310582940", "currency": "ARS", "status": "ACTIVE", "balance": "0.00" },
    { "id": "…", "accountNumber": "4829103755", "currency": "USD", "status": "ACTIVE", "balance": "0.00" } ] }
```

### Customer

| Method | Path | Description | Rules |
|---|---|---|---|
| GET | `/me` | Current user: id, email and role. | P1 |
| GET | `/wallets` | My open wallets with account number, balance and status, ARS first. | W10, W14 |
| GET | `/wallets/{walletId}` | One of my open wallets; a closed one or another customer's answers `404 WALLET_NOT_FOUND`. | W10, S4 |
| GET | `/wallets/{walletId}/entries` | Wallet history, newest first, paginated. | L6, W10 |
| POST | `/wallets/{walletId}/close` | Close the wallet. `204`, also when it was already closed, so a retry is safe; afterwards the wallet answers `404`. | W8, W9, W13 |
| POST | `/transfers` | Send money from one of my wallets to an account number. **Idempotency-Key.** `201`. | T1–T6, T8, I1–I6 |
| GET | `/transfers/{transferId}` | A transfer I sent or received through an open wallet; anyone else gets `404 TRANSFER_NOT_FOUND`. | S4, W10 |
| POST | `/wallets/{walletId}/withdrawals` | Request a withdrawal. **Idempotency-Key.** `202` with status `PENDING`. | CO1–CO5, I1–I6 |
| GET | `/withdrawals/{withdrawalId}` | One of my withdrawals from an open wallet; anyone else gets `404 WITHDRAWAL_NOT_FOUND`. | S4, W10 |

```http
GET /api/v1/wallets
Authorization: Bearer eyJ...

200 OK
[ { "id": "…", "accountNumber": "7310582940", "currency": "ARS", "status": "ACTIVE", "balance": "0.00" },
  { "id": "…", "accountNumber": "4829103755", "currency": "USD", "status": "ACTIVE", "balance": "0.00" } ]
```

```http
GET /api/v1/wallets/{walletId}/entries?page=0&size=20
Authorization: Bearer eyJ...

200 OK
{ "content": [
    { "id": "…", "transactionId": "…", "type": "TRANSFER", "direction": "DEBIT", "amount": "2500.00",
      "createdAt": "2026-11-20T15:04:05Z", "counterpartAccountNumber": "4829103755" },
    { "id": "…", "transactionId": "…", "type": "CASH_IN", "direction": "CREDIT", "amount": "10000.00",
      "createdAt": "2026-11-20T14:00:00Z", "counterpartAccountNumber": null } ],
  "page": 0, "size": 20, "totalElements": 2, "totalPages": 1 }
```

`counterpartAccountNumber` is the other wallet's account number on transfers and `null` otherwise.

```http
POST /api/v1/transfers
Idempotency-Key: 7f9c2ba4-e88f-11ee-8a1b-0242ac120002
{ "sourceWalletId": "…", "destinationAccountNumber": "4829103755", "amount": "2500.00", "description": "Dinner" }

201 Created
{ "id": "…", "sourceAccountNumber": "7310582940", "destinationAccountNumber": "4829103755",
  "currency": "ARS", "amount": "2500.00", "description": "Dinner", "createdAt": "2026-11-20T15:04:05Z" }
```

```http
POST /api/v1/wallets/{walletId}/withdrawals
Idempotency-Key: 4b1d6f0e-2c3a-4f5e-9a7b-1c2d3e4f5a6b
{ "amount": "1500.00", "destination": "CBU 0170099220000067797370" }

202 Accepted
{ "id": "…", "walletId": "…", "currency": "ARS", "amount": "1500.00",
  "destination": "CBU 0170099220000067797370", "status": "PENDING",
  "createdAt": "2026-11-20T16:00:00Z", "settledAt": null }
```

The destination is shown only to the owner of the wallet (CO1). `settledAt` is set once the provider
settles the withdrawal.

### Administrator

| Method | Path | Description | Rules |
|---|---|---|---|
| GET | `/admin/wallets?ownerId={userId}` or `?accountNumber={number}` | Customer wallets, closed ones included, with their owner: all of a customer's, or the one with that account number. Exactly one of the two parameters, or `400 VALIDATION_ERROR`. Open wallets first (ARS first), then closed ones, newest first. An unknown owner or account number gives an empty list. | W11 |
| GET | `/admin/wallets/{walletId}/entries` | History of any customer wallet, closed ones included; same shape as the customer's. | W11, L6 |
| PUT | `/admin/wallets/{walletId}/status` | Set the status to `ACTIVE`, `DEBIT_BLOCKED` or `FROZEN`. Body: `{ "status": "FROZEN", "reason": "…" }` (reason 1–200 characters). `200` with the wallet. A closed wallet answers `409 WALLET_CLOSED`. | W5, W7, W9, W13 |
| POST | `/admin/wallets/{walletId}/replacement` | Open a replacement for a closed wallet. Body: `{ "reason": "…" }` (1–200 characters). `201` with the new wallet. | W1, W12, W13 |

System wallets are not customer wallets: every administrator endpoint answers `404 WALLET_NOT_FOUND`
for them.

```http
PUT /api/v1/admin/wallets/{walletId}/status
Authorization: Bearer eyJ...
{ "status": "FROZEN", "reason": "Chargeback under investigation" }

200 OK
{ "id": "…", "accountNumber": "7310582940", "ownerId": "…", "currency": "ARS", "status": "FROZEN",
  "balance": "1500.00", "createdAt": "2026-11-20T14:00:00Z" }
```

```http
POST /api/v1/admin/wallets/{walletId}/replacement
Authorization: Bearer eyJ...
{ "reason": "Customer asked to use ARS again" }

201 Created
{ "id": "…", "accountNumber": "5038172264", "ownerId": "…", "currency": "ARS", "status": "ACTIVE",
  "balance": "0.00", "createdAt": "2026-12-02T10:00:00Z" }
```

The reason is never shown to the customer (W14).

### Payment provider webhooks

Authenticated by HMAC signature, not by JWT ([ADR-0008](adr/0008-signed-provider-webhooks.md)).

| Method | Path | Description | Rules |
|---|---|---|---|
| POST | `/webhooks/cash-ins` | Funds arrived for a wallet, named by its account number. `201` first time, `200` with the original result on repetition. | CI1–CI7, S5, S6 |
| POST | `/webhooks/withdrawals/{withdrawalId}/settlement` | Outcome of a withdrawal: its id (the same as in the path), `COMPLETED` or `FAILED`, and the provider's reference. `200` the first time and on an identical repetition. | CO6–CO9, S5, S6 |

```http
POST /api/v1/webhooks/cash-ins
X-Provider-Timestamp: 1763650000
X-Provider-Signature: sha256=5d41402abc4b2a76b9719d911017c592...
{ "reference": "PRV-000123", "accountNumber": "7310582940", "currency": "ARS", "amount": "10000.00" }

201 Created
{ "id": "…", "reference": "PRV-000123", "accountNumber": "7310582940", "currency": "ARS",
  "amount": "10000.00", "createdAt": "2026-11-20T15:04:05Z" }
```

```http
POST /api/v1/webhooks/withdrawals/{withdrawalId}/settlement
X-Provider-Timestamp: …
X-Provider-Signature: sha256=…
{ "withdrawalId": "…", "outcome": "COMPLETED", "reference": "PRV-PAYOUT-778" }

200 OK
{ "withdrawalId": "…", "status": "COMPLETED", "reference": "PRV-PAYOUT-778",
  "settledAt": "2026-11-20T18:00:00Z" }
```

### Operations

| Method | Path | Description |
|---|---|---|
| GET | `/livez` | Whether the application is alive. Public. |
| GET | `/readyz` | Whether it accepts requests. Public. |

Metrics and the complete health check are served on a separate management port, `8081`, reachable only
inside the Docker network (S12):

| Method | Path (port `8081`) | Description |
|---|---|---|
| GET | `/actuator/health` | Health, including the database. |
| GET | `/actuator/prometheus` | Metrics in the Prometheus format. |

Besides the standard metrics of Spring Boot (HTTP requests, JVM, database connections, Kafka clients),
wallet-core publishes:

| Metric | Type | Labels | Rules |
|---|---|---|---|
| `mypocket.transactions.amount` | Count and total amount | `type` (the ledger transaction type), `currency` | O1 |
| `mypocket.cashin.rejected` | Counter | `reason` (the error code) | CI7 |
| `mypocket.transfer.rejected` | Counter | `reason` | O2 |
| `mypocket.withdrawal.rejected` | Counter | `reason` | O2 |
| `mypocket.idempotency.replayed` | Counter | `operation` (`TRANSFER`, `WITHDRAWAL`) | O3 |
| `mypocket.outbox.pending` | Gauge | none | O5 |
| `mypocket.outbox.pending.age` | Gauge, in seconds: age of the oldest | none | O5 |
| `mypocket.withdrawal.pending` | Gauge | none | O6 |
| `mypocket.withdrawal.pending.age` | Gauge, in seconds: age of the oldest | none | O6 |

Prometheus names use underscores and a suffix, for example `mypocket_transfer_rejected_total` or
`mypocket_outbox_pending_age_seconds`.

## Events (Kafka)

JSON, one envelope for every event. The key is the wallet id, so events of one wallet keep their
order inside a partition (E3).

```json
{
  "eventId": "01a2381f-9c3e-7b51-b2a4-5f0c8d3e1a77",
  "type": "TransferCompleted",
  "version": 1,
  "occurredAt": "2026-11-20T15:04:05.123456Z",
  "payload": { "transferId": "01a2381f-9c3d-7d02-9e61-0b7f4c2a9d15",
               "sourceWalletId": "01a1f6b2-3c84-7e0a-8d5f-6a9b2c4e7f01",
               "destinationWalletId": "01a1f6b9-77d2-7a3c-9b10-2e5d8f4a6c93",
               "currency": "ARS", "amount": "2500.00" }
}
```

| Topic | Event | Producer → Consumer | Key | Payload |
|---|---|---|---|---|
| `wallet.transfers` | `TransferCompleted` | wallet-core → fraud-detector | sender wallet id | `transferId`, `sourceWalletId`, `destinationWalletId`, `currency`, `amount` |
| `fraud.alerts` | `FraudAlertTriggered` | fraud-detector → wallet-core | wallet id | `walletId`, `requestedStatus` (`DEBIT_BLOCKED` or `FROZEN`), `rule`, `detail` |

- `eventId` is a UUID, unique per event; consumers deduplicate by it (E2). `occurredAt` is when the
  transfer happened; for an alert, when the transfer that raised it happened. Amounts are strings, as in the REST API.
- Both topics have 3 partitions. wallet-core creates them and starts reading `fraud.alerts` the first
  time it reaches Kafka, so it starts even while Kafka is down or its host name does not resolve (E5).
- Consumers ignore unknown fields, so a producer can add fields without breaking them, and accept
  only the `version` they know (today `1`).
- wallet-core reads `fraud.alerts` as the consumer group `wallet-core` and commits an alert's offset
  only after the alert's transaction commits. An alert it cannot process yet (for example, while its
  database is down) is retried with the relay's backoff and never skipped.
- fraud-detector reads `wallet.transfers` as the consumer group `fraud-detector`, from the earliest
  offset the first time, and commits a transfer's offset only after the alert it raised, if any, was
  published. An alert that cannot be published is retried (1 second, doubling up to 1 minute, with no
  limit) and the transfer is never skipped. A transfer event it cannot read (malformed, another type,
  an unknown version, without a valid `eventId`, `occurredAt` or `sourceWalletId`, or with an
  `occurredAt` more than 5 minutes ahead of the detector's clock) is logged and discarded (F5). Any
  other failure while counting a transfer is logged as an error and the transfer is skipped, so one
  event never stops the others.
- fraud-detector raises the alerts of F1 with `requestedStatus` `DEBIT_BLOCKED`, `rule`
  `TRANSFER_RATE` and a `detail` with the number of transfers in the window. The alert's `eventId` is
  derived from the `eventId` of the transfer that raised it (a name-based UUID of
  `FraudAlertTriggered:<transfer eventId>`), so an alert published again after a failed attempt
  keeps its id and wallet-core ignores the repeat (E2).
- `rule` is 1 to 50 uppercase letters, digits or `_`; `detail` is 1 to 120 characters without control,
  formatting or line separator characters. wallet-core records them as the reason of the status
  change (`TRANSFER_RATE: 11 transfers in 60 s`, W13). A `detail` outside its format does not stop
  the restriction: only the rule is recorded; a `rule` outside its format is recorded as
  `UNKNOWN_RULE`. An alert without a valid `walletId` or `requestedStatus` is logged and discarded (E6).

```json
{
  "eventId": "597b6bb9-9906-31d8-b4ac-cb8deb06c304",
  "type": "FraudAlertTriggered",
  "version": 1,
  "occurredAt": "2026-11-20T15:04:05.123456Z",
  "payload": { "walletId": "01a1f6b2-3c84-7e0a-8d5f-6a9b2c4e7f01", "requestedStatus": "DEBIT_BLOCKED",
               "rule": "TRANSFER_RATE", "detail": "11 transfers in 60 s" }
}
```

This contract is the only coupling between the services (ADR-0002); fraud-detector's tests check its
events against the two examples above. Events carry identifiers only, never personal data (P1).
