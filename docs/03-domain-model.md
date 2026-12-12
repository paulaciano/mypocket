# 3. Domain Model and Business Rules

Every rule has an ID (for example `T3`). Tests reference these IDs in their display name so each rule
can be traced to the tests that verify it.

## Glossary

| Term | Meaning |
|---|---|
| **User** | A person who logs in: a customer or an administrator. Identified by a platform-generated user id. |
| **Wallet** | Where a customer holds money in one currency, with its balance and status. Each customer has at most one open wallet per currency. MyPocket as a whole is a digital wallet product; in these documents "wallet" always means this per-currency wallet. |
| **Account number** | The public 10-digit number of a wallet, used to receive cash-ins and transfers. It names a wallet; it is not a separate concept. |
| **System wallet** | A platform wallet with no owner and no account number, the counterpart of money entering, leaving or in transit (`EXTERNAL`, `WITHDRAWALS_IN_TRANSIT`). |
| **Transaction** | One money movement in the ledger (cash-in, transfer, withdrawal and its settlement or reversal). |
| **Entry** | One side of a transaction on one wallet: a debit or a credit. |
| **External account** | An account at another institution, outside the platform: the destination of a withdrawal. |
| **Provider reference** | The payment provider's identifier of a cash-in or a payout. |
| **Rejected operation** | A money operation that a business rule rejected, recorded for audit. It moves no money. |

## Entities

```mermaid
erDiagram
    USER ||--|{ WALLET : owns
    WALLET ||--o{ LEDGER_ENTRY : "has"
    TRANSACTION ||--|{ LEDGER_ENTRY : "is made of"
    WALLET ||--o{ WITHDRAWAL : "requests"
    WALLET ||--o{ WALLET_STATUS_CHANGE : "records"
    WITHDRAWAL ||--|{ TRANSACTION : "is settled by"
    USER ||--o{ IDEMPOTENCY_RECORD : "sends"
```

| Entity | Main attributes |
|---|---|
| **User** | id, email (unique, case-insensitive), password hash, role (`CUSTOMER`, `ADMIN`), created at |
| **Wallet** | id, account number (customer wallets), owner (user, or none for system wallets), kind (`CUSTOMER`, `SYSTEM`), system purpose, currency, status, balance, created at |
| **WalletStatusChange** | id, wallet, previous status (none when the wallet is opened as a replacement), new status, reason, who made it (`ADMIN` or `CUSTOMER` with their user id, or `FRAUD_DETECTOR`), created at |
| **Transaction** | id, type (`CASH_IN`, `TRANSFER`, `WITHDRAWAL`, `WITHDRAWAL_SETTLEMENT`, `WITHDRAWAL_REVERSAL`), currency, amount, external reference (the provider reference of a cash-in, the withdrawal id of a withdrawal and its settlement or reversal), description (transfers), created at |
| **LedgerEntry** | id, transaction, wallet, direction (`DEBIT`, `CREDIT`), amount, created at |
| **Withdrawal** | id, wallet, amount, destination (external account), status (`PENDING`, `COMPLETED`, `FAILED`), payout state (to request, requested, cancellation requested), payout attempts, next attempt time and when the provider accepted the payout, provider reference, created at, settled at |
| **IdempotencyRecord** | user, key, request fingerprint, response status, response body, created at |
| **RejectedOperation** | id, type (`CASH_IN`, `TRANSFER`, `WITHDRAWAL`), reason (the error code), user (customer operations), provider reference (cash-ins), source wallet, destination account number, currency, amount, created at |
| **OutboxEvent** | id, type, aggregate key, payload (JSON), created at, published at |
| **ProcessedEvent** | event id of a consumed event, processed at |

### System wallets

Double-entry bookkeeping needs a counterpart for money that enters or leaves the platform. Per currency
there are two system wallets, created by migration:

| Purpose | Used for |
|---|---|
| `EXTERNAL` | Counterpart of cash-ins (money comes from outside) and of completed withdrawals (money goes outside). Its ledger balance is negative: it represents what the platform owes customers. |
| `WITHDRAWALS_IN_TRANSIT` | Holds money of pending withdrawals until the provider confirms or rejects them. |

### Movements in the ledger

| Operation | DEBIT | CREDIT |
|---|---|---|
| Cash-in | `EXTERNAL` | customer wallet |
| Transfer | sender wallet | recipient wallet |
| Withdrawal requested | customer wallet | `WITHDRAWALS_IN_TRANSIT` |
| Withdrawal completed | `WITHDRAWALS_IN_TRANSIT` | `EXTERNAL` |
| Withdrawal failed | `WITHDRAWALS_IN_TRANSIT` | customer wallet |

The balance of a wallet is `sum(CREDIT) − sum(DEBIT)` of its entries.

## Business rules

### Money (M)
- **M1** Amounts are decimal with at most 2 fractional digits and at most 13 integer digits, for both ARS and USD. Amounts with more digits are rejected, never rounded.
- **M2** Every operation amount is strictly greater than zero.
- **M3** Supported currencies are ARS and USD. Any other currency is rejected.
- **M4** Money only moves between wallets of the same currency.

### Users (U)
- **U1** Email is required, must be a valid address of at most 254 characters, and is unique ignoring case. It is used only to log in (P1).
- **U2** Password is not blank and has between 8 and 64 characters, and at most 72 bytes in UTF-8 (the limit of the hashing algorithm; longer passwords are rejected, never truncated). It is stored only as a hash.
- **U3** Registering creates the user with role `CUSTOMER` and one `ACTIVE` wallet per supported currency, with zero balance, in the same transaction.
- **U4** Login with a wrong email or a wrong password gives the same error, so it does not reveal whether the email exists.
- **U5** The administrator user is created at startup from configuration if it does not exist. Registration never creates administrators.

### Personal data (P)
- **P1** Personal data (email, password hash) is stored only in the user module. It never appears in other tables, events, logs, or in responses about other customers.
- **P2** Customers, wallets, transfers and events refer to people only through platform-generated identifiers (user id, wallet id, account number).

### Wallets (W)
- **W1** A customer has at most one wallet per currency that is not `CLOSED`. Registration opens one in each currency.
- **W2** A new wallet is `ACTIVE` and gets a unique **account number**: 10 digits, the last one a Luhn check digit, generated randomly by the platform and never reused.
- **W3** Status rules for money movement:

  | Status | Receive (cash-in, incoming transfer) | Send (outgoing transfer, withdrawal request) |
  |---|---|---|
  | `ACTIVE` | yes | yes |
  | `DEBIT_BLOCKED` | yes | no |
  | `FROZEN` | no | no |
  | `CLOSED` | no | no |

- **W4** Withdrawals already `PENDING` are still settled (completed or reversed) whatever the wallet status, except that a `CLOSED` wallet never has pending withdrawals (W8).
- **W5** An administrator can move a wallet between `ACTIVE`, `DEBIT_BLOCKED` and `FROZEN` in any direction, giving a reason. Setting the status the wallet already has is not an error and changes nothing.
- **W6** The fraud detector can restrict a wallet through a fraud alert that asks for `DEBIT_BLOCKED` or `FROZEN`. An alert only makes a wallet more restrictive (`ACTIVE` < `DEBIT_BLOCKED` < `FROZEN`); it never relaxes it and has no effect on a closed wallet.
- **W7** Only an administrator can lift or relax a restriction.
- **W8** A customer can close their own wallet only if it is `ACTIVE`, its balance is zero and it has no `PENDING` withdrawals.
- **W9** `CLOSED` is final: a closed wallet cannot change status again. Its account number is not reassigned.
- **W10** A customer can only see and operate their own wallets that are not closed. Another customer's wallet, or one of their own that is closed, answers as if it did not exist; so do its history and the transfers and withdrawals seen through it. Two exceptions keep retries safe: closing an already closed wallet again succeeds without changing anything, and repeating a transfer or withdrawal with its `Idempotency-Key` returns the stored response (I3).
- **W11** Only an administrator sees closed wallets and their history.
- **W12** An administrator can open a replacement for a closed wallet, giving a reason: a new `ACTIVE` wallet of the same owner and currency, with a new id and a new account number (W2). It is possible only while the owner has no other open wallet in that currency (W1). A closed wallet is never reopened and its account number never names another wallet, so whoever knew it cannot send money to the replacement.
- **W13** Every status change is recorded, and the records are never updated or deleted: an administrator's change with its reason, a customer closing a wallet, the opening of a replacement, and a restriction by a fraud alert, with the alert's rule and detail as its reason (`TRANSFER_RATE: 11 transfers in 60 s`), or only the rule if the detail does not follow the event contract. A change that leaves the status as it was is not recorded.
- **W14** The reason of a status change has 1 to 200 characters, without control, formatting or line separator characters. It is internal: the customer sees only the status, and it is never logged; of a fraud alert, only the rule is logged.

### Ledger (L)
- **L1** Every money movement is one transaction with at least two entries, and the total of its debits equals the total of its credits.
- **L2** Ledger entries and transactions are never updated or deleted, not even directly in the database. Corrections are new transactions.
- **L3** The cached balance of a customer wallet always equals the balance computed from its entries.
- **L4** The balance of a customer wallet is never negative.
- **L5** System wallets have no cached balance; their balance is always computed from their entries.
- **L6** A wallet's history lists its entries from newest to oldest, paginated, with the transaction type and, for transfers, the counterpart's account number.
- **L7** An operation that cannot lock its wallets within 5 seconds is rejected as temporarily unavailable and changes nothing, so the client can retry it.

### Idempotency (I)
- **I1** Transfer and withdrawal requests require an `Idempotency-Key` header (1 to 100 visible ASCII characters). A missing or invalid key is rejected.
- **I2** Keys are scoped per user: two users may use the same key independently.
- **I3** Repeating a request with the same key and the same body returns the original response (status and body) and moves no money.
- **I4** Reusing a key with a different body or for a different operation is rejected. Bodies are compared by their parsed values, so formatting or field order does not make them different.
- **I5** Two concurrent requests with the same key result in a single operation; the other one receives the original response.
- **I6** Only successful responses are stored. A request rejected by a business rule (for example insufficient funds) can be retried with the same key and is evaluated again.
- **I7** Idempotency records do not expire.

### Cash-in (CI)
- **CI1** A cash-in arrives only through a provider webhook with a valid signature (see S5), and names the destination wallet by its account number. An unknown account number is rejected.
- **CI2** A cash-in is identified by the provider's reference (1 to 100 letters, digits or `.`, `_`, `:`, `-`). The same reference is applied only once; repeating it, even concurrently, returns the original result.
- **CI3** The same provider reference with different data (account number, amount or currency) is rejected.
- **CI4** The currency of the cash-in must match the wallet's currency.
- **CI5** A cash-in to a wallet that cannot receive money (W3) is rejected, and the provider keeps the money. A rejected cash-in is not applied and does not reserve its reference: if the provider retries it, it is evaluated again.
- **CI6** Cash-ins have no business amount limit; only the format limits of M1 apply.
- **CI7** Every cash-in with a valid signature that a business rule rejects (unknown account, reference conflict, currency mismatch, wallet that cannot receive) is logged with the provider reference, the account number and the reason, and counted in the `mypocket.cashin.rejected` metric by reason. Requests with an invalid signature are logged without their content, since it cannot be trusted (S5).

### Transfers (T)
- **T1** The sender chooses one of their wallets and the destination wallet's account number. An unknown account number is rejected.
- **T2** Source and destination must be different wallets, and of the same currency (M4). Transfers between two wallets of the same customer are therefore impossible (W1).
- **T3** The source wallet must be able to send and the destination wallet must be able to receive (W3). A wallet that cannot send is rejected before anything about the destination is checked.
- **T4** The sender's balance must cover the amount.
- **T5** The amount cannot exceed the per-operation limit of the currency.
- **T6** A transfer is atomic: both balances change together or neither changes.
- **T7** Concurrent transfers, including opposite transfers between the same two wallets, never deadlock and never lose or create money.
- **T8** A transfer has an optional description of up to 140 characters, without control, formatting (such as text direction overrides) or line separator characters. Both sides see it; it is never logged or recorded with rejected operations.

### Cash-out (CO)
- **CO1** The customer chooses one of their wallets, an amount and a destination (an external account identifier: 1 to 100 letters, digits, spaces or `.`, `_`, `:`, `-`, with at least one letter or digit). The destination is financial data of the customer: only the owner sees it, and it is never logged nor recorded with rejected operations.
- **CO2** The wallet must be able to send (W3) and its balance must cover the amount.
- **CO3** The amount cannot exceed the per-operation limit of the currency.
- **CO4** The total of the wallet's `PENDING` and `COMPLETED` withdrawals in the current calendar day, plus the new amount, cannot exceed the daily limit of the currency. The day is measured in the platform time zone (`America/Argentina/Buenos_Aires` by default).
- **CO5** Requesting a withdrawal moves the money to `WITHDRAWALS_IN_TRANSIT` immediately and leaves the withdrawal `PENDING`.
- **CO6** The provider settles a withdrawal through a signed webhook that names the withdrawal, with the outcome `COMPLETED` or `FAILED`. A withdrawal is never both completed and reversed.
- **CO7** `COMPLETED` moves the money from `WITHDRAWALS_IN_TRANSIT` to `EXTERNAL`. `FAILED` returns it to the customer wallet.
- **CO8** Only `PENDING` withdrawals can be settled, once. Repeating the same outcome with the same provider reference is accepted with no effect; a different outcome or reference for a settled withdrawal is rejected. A settled withdrawal gets no further payout request.
- **CO9** Settlement is applied whatever the wallet status (W4).
- **CO10** The payout of a withdrawal is requested from the provider right after the withdrawal is stored, never inside the customer's request, and always with the withdrawal id, so the provider pays it at most once ([ADR-0011](adr/0011-payout-requests-with-retries-and-confirmed-cancellation.md)).
- **CO11** A failed payout request is retried with exponential backoff and jitter (about 1 s, doubling, at most 10 minutes apart) for up to 6 hours after the withdrawal was requested. Pending retries survive a restart.
- **CO12** If the provider has not settled a withdrawal 24 hours after accepting its payout, or the payout request could not be delivered within its retry window, the platform asks the provider to cancel the payout.
- **CO13** Money returns to the wallet only when the provider confirms the cancellation (the withdrawal becomes `FAILED`). If the provider reports the payout as paid, the withdrawal becomes `COMPLETED`. If it is still in progress, or the provider cannot be reached, the platform asks again 15 minutes later. Money never both leaves through the provider and returns to the wallet.

### Fraud (F)
- **F1** The fraud detector raises an alert asking for `DEBIT_BLOCKED` when a wallet sends more than N transfers within any 60-second window (N configurable, default 10): with N = 10, the 11th transfer raises it. The window is measured with the time of each transfer, not when the detector reads it, so transfers read together after an outage count when they happened, and a burst read late still raises an alert. Each wallet is counted on its own, so the ARS and USD wallets of one customer are counted apart.
- **F2** Only one alert is raised per wallet per window: after an alert, the next one for the same wallet needs a transfer at least 60 seconds later (by transfer time) that again completes more than N within a window.
- **F3** Processing the same transfer event twice does not count it twice. An alert that cannot be published is retried until it is, with the same event id, and the transfer is not skipped meanwhile.
- **F4** The detector keeps its windows in memory. After a restart the windows start empty. A wallet is forgotten once nothing of it was read for 60 seconds and its latest transfer is more than 2 minutes older than the latest transfer read; while no transfers arrive, as during an outage, nothing is forgotten.
- **F5** A transfer event that cannot be read (malformed, another type, an unknown version, without a valid event id, time or sender wallet, or with a time more than 5 minutes ahead of the detector's clock) is logged with its event id and discarded; it counts for nothing and does not stop the following events.

### Events (E)
- **E1** Each completed transfer emits a `TransferCompleted` event, written in the same transaction as the transfer.
- **E2** Events are published at least once. Consumers deduplicate by event id: a repeated fraud alert changes nothing, even if an administrator lifted the restriction in between.
- **E3** Events of the same wallet are published in the order they were committed.
- **E4** Each fraud alert emits a `FraudAlertTriggered` event, with the requested status, the rule and a short detail, that wallet-core consumes to restrict the wallet (W6).
- **E5** Money operations never wait for Kafka. While it is unavailable, events wait in the outbox and are published, in order, when it is back, also after a restart.
- **E6** A fraud alert that cannot be applied (malformed, an unknown version, without a valid wallet id or requested status, or naming a wallet that does not exist or is not a customer wallet) is logged with its event id and discarded; it changes nothing.

### Rejected operations (R)
- **R1** Every money operation rejected by a business rule (cash-ins with a valid signature, and customer transfers and withdrawals) is recorded with its type, the identifiers it named, the amount, the currency, the reason and the time. The record is kept even though the operation rolls back; if it cannot be written, the failure is logged and the caller still receives the original rejection.
- **R2** Rejected operations move no money, are not part of the ledger, and are never updated or deleted.
- **R3** Requests rejected before reaching the business rules (invalid signature, malformed or invalid body, missing authentication or idempotency key) are not recorded. Transfer descriptions are never recorded.

### Observability (O)
- **O1** Every money movement is counted, with its amount, in the `mypocket.transactions.amount` metric by transaction type and currency, once its database transaction commits: an operation that rolls back or repeats an earlier one counts nothing. Metric amounts are approximate (floating point); the exact figures are always those of the ledger.
- **O2** Every transfer and withdrawal rejected by a business rule is counted by reason in the `mypocket.transfer.rejected` and `mypocket.withdrawal.rejected` metrics. They count what R1 records; cash-ins have their own metric (CI7).
- **O3** Every request answered with the stored response of an earlier one (I3, I5) is counted by operation in the `mypocket.idempotency.replayed` metric, and logged with the user id, never with the key, so that a client that retries too much can be noticed and found.
- **O4** Metrics never carry identifiers (users, wallets, account numbers, references, idempotency keys) or personal data: their labels only take values from small fixed sets, such as a currency or a rejection reason.
- **O5** The events waiting in the outbox to be published (E1) are measured by count and by the age of the oldest, in the `mypocket.outbox.pending` and `mypocket.outbox.pending.age` metrics. A growing age means the events are not leaving, for example because Kafka is unreachable (E5).
- **O6** The withdrawals waiting for their settlement (CO6) are measured by count and by the age of the oldest, in the `mypocket.withdrawal.pending` and `mypocket.withdrawal.pending.age` metrics. The figures of O5 and O6 are read from the database each time the metrics are read, so they are the same on every instance and right after a restart; an age is zero when nothing is waiting.

## Configuration defaults

| Setting | ARS | USD |
|---|---|---|
| Per-operation limit (transfers and withdrawals) | 1,000,000.00 | 5,000.00 |
| Daily withdrawal limit per wallet | 2,000,000.00 | 10,000.00 |

| Setting | Default |
|---|---|
| Platform time zone | `America/Argentina/Buenos_Aires` |
| Fraud rule: max transfers per 60 s (`mypocket.fraud.transfer-rate.max-transfers`) | 10 |
| Payout request retry delay | 1 second, doubling up to 10 minutes |
| Payout request retry window | 6 hours |
| Payout settlement deadline | 24 hours after the provider accepts it |
| Payout cancellation re-check | 15 minutes after an "in progress" answer or an unreachable provider |
| Event relay retry while Kafka is unavailable | 1 second, doubling up to 1 minute, with no time limit |
| Fraud alert publishing retry while Kafka is unavailable | 1 second, doubling up to 1 minute, with no time limit |
