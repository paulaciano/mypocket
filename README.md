# MyPocket

**English** · [Español](README.es.md)

**Backend core of a digital wallet:** multi-currency wallets, cash-in, instant P2P transfers and
withdrawals, on an immutable double-entry ledger, with real-time fraud detection through Kafka events.

[![CI](https://github.com/paulaciano/mypocket/actions/workflows/ci.yml/badge.svg)](https://github.com/paulaciano/mypocket/actions/workflows/ci.yml)
![Java 25](https://img.shields.io/badge/Java-25-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot 4](https://img.shields.io/badge/Spring%20Boot-4-6DB33F?logo=springboot&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-4169E1?logo=postgresql&logoColor=white)
![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)

---

## What does it do?

| | Feature |
|---|---|
| 👤 **Accounts** | Sign-up, JWT login, `CUSTOMER` and `ADMIN` roles. Signing up opens one wallet in ARS and one in USD, each with its own account number. |
| 📒 **Ledger** | Every movement is an immutable, balanced double-entry transaction. Balances can never go negative, and every cent can be traced. |
| 📥 **Cash-in** | Money arrives through webhooks signed by the payment provider. A repeated webhook never credits a wallet twice. |
| 💸 **Transfers** | Instant, atomic transfers to any account number in the same currency. A repeated request (same `Idempotency-Key`) gets the original answer instead of sending the money again. |
| 🏧 **Withdrawals** | Money to an external account, reserved at once and paid out by the provider, with per-operation and daily limits. If the payout fails or is cancelled, the money returns to the wallet. |
| 🔒 **Wallet lifecycle** | Administrators can block debits or freeze a wallet. Customers can close a wallet, and an administrator can open a replacement with a new account number. |
| 🚨 **Fraud detection** | A separate service watches every transfer through Kafka and blocks the debits of a wallet that sends more than 10 transfers within one minute, recording why. |

The API is the whole product: there is no user interface. The payment provider is simulated by a
script that sends signed webhooks, like a real one would.

## Architecture at a glance

Two services that share no code and no database and talk only through Kafka, so either can be
replaced ([ADR-0002](docs/adr/0002-services-communicate-only-through-kafka.md)).

```mermaid
flowchart LR
    C([Customer / Admin]) -->|REST + JWT| WC
    P([Payment provider<br/>simulated]) -->|signed webhooks| WC
    WC -->|payout requests| P
    subgraph Platform
        WC[wallet-core] -->|SQL| PG[(PostgreSQL)]
        WC -->|TransferCompleted| K[(Kafka)]
        K --> FD[fraud-detector]
        FD -->|FraudAlertTriggered| K
        K -->|restrict wallet| WC
    end
```

- **wallet-core** owns all the money: users, wallets, ledger, cash-in, transfers and withdrawals. It is
  a modular monolith organized by feature.
- **fraud-detector** reads transfer events and asks for a wallet to be restricted. It has no database.

**Stack:** Java 25 · Spring Boot 4 (Web MVC, Data JPA, Security, Validation, Actuator) · PostgreSQL ·
Flyway · Kafka · springdoc-openapi · Testcontainers · Docker Compose · GitHub Actions.

## How to try it on your machine

### 1. Requirements

| Tool | What for | How to check it |
|------|----------|-----------------|
| [Docker](https://docs.docker.com/get-started/get-docker/) (Docker Desktop or Docker Engine), **running** | Run the platform | `docker info` answers without errors |
| [Git](https://git-scm.com/downloads) | Clone the repository | `git --version` |
| `curl`, `openssl` and [`jq`](https://jqlang.org/download/) | Try the API from the terminal and simulate the payment provider | `jq --version` (macOS and most Linux distributions already include `curl` and `openssl`) |
| [JDK 25](https://adoptium.net/temurin/releases/?version=25) | Only to run the tests or start the service from the sources | `java -version` shows `25` |

There is no need to install Maven, PostgreSQL or Kafka: the project includes the Maven wrapper
(`./mvnw`), and the database and Kafka run in containers. Ports `8080` (the API), `5432` (PostgreSQL)
and `9094` (Kafka) must be free.
On Windows, run the commands in [WSL](https://learn.microsoft.com/windows/wsl/install) or Git Bash.

### 2. Clone and start

```bash
git clone https://github.com/paulaciano/mypocket.git
cd mypocket
docker compose up --build
```

The first run takes a few minutes, because it builds the services and downloads the images. The
platform is ready when the log shows `Started WalletCoreApplication` (and `Started FraudDetectorApplication`); check it from another terminal:

```bash
curl localhost:8080/actuator/health   # {"groups":["liveness","readiness"],"status":"UP"}
```

The platform starts with the development profile, which uses example credentials only and creates a
**development administrator**: `admin@example.com`, with the password `admin-dev-example`.

| | URL |
|---|---|
| Swagger UI | http://localhost:8080/swagger-ui.html |
| OpenAPI specification | http://localhost:8080/v3/api-docs |
| Health | http://localhost:8080/actuator/health |

### 3. Try the API from the terminal

This walkthrough follows the money: two customers sign up, one receives money from outside, sends
part of it to the other and withdraws some more. Run the blocks in order, in the same terminal, from
the repository folder.

**Sign up two customers and log in.** Each one gets an ARS and a USD wallet.

```bash
curl -s -X POST localhost:8080/api/v1/auth/register -H 'Content-Type: application/json' \
  -d '{"email": "ana@example.com", "password": "ana-secure-password"}'
curl -s -X POST localhost:8080/api/v1/auth/register -H 'Content-Type: application/json' \
  -d '{"email": "bruno@example.com", "password": "bruno-secure-password"}'

ANA=$(curl -s -X POST localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email": "ana@example.com", "password": "ana-secure-password"}' | jq -r .accessToken)
BRUNO=$(curl -s -X POST localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email": "bruno@example.com", "password": "bruno-secure-password"}' | jq -r .accessToken)
```

**See the wallets** and keep the ARS ones (always listed first):

```bash
curl -s localhost:8080/api/v1/wallets -H "Authorization: Bearer $ANA" | jq

ANA_WALLET=$(curl -s localhost:8080/api/v1/wallets -H "Authorization: Bearer $ANA" | jq -r '.[0].id')
ANA_ACCOUNT=$(curl -s localhost:8080/api/v1/wallets -H "Authorization: Bearer $ANA" | jq -r '.[0].accountNumber')
BRUNO_ACCOUNT=$(curl -s localhost:8080/api/v1/wallets -H "Authorization: Bearer $BRUNO" | jq -r '.[0].accountNumber')
```

**Receive money from outside.** The payment provider announces it with a signed webhook;
`scripts/provider.sh` plays that role:

```bash
scripts/provider.sh cash-in "$ANA_ACCOUNT" ARS 10000
```

**Transfer to another customer.** Each transfer needs a new `Idempotency-Key`: sending the same
request with the same key again returns the original answer without moving the money twice.

```bash
curl -s -X POST localhost:8080/api/v1/transfers -H "Authorization: Bearer $ANA" \
  -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
  -d "{\"sourceWalletId\": \"$ANA_WALLET\", \"destinationAccountNumber\": \"$BRUNO_ACCOUNT\", \"amount\": \"2500.00\", \"description\": \"Dinner\"}" | jq
```

Amounts are always JSON strings with up to 2 decimals (`"2500.00"`), never numbers.

**Withdraw to an external account.** The answer is `202` with status `PENDING`: the money is reserved
until the provider settles the payout. Settle it with the provider script:

```bash
WITHDRAWAL=$(curl -s -X POST localhost:8080/api/v1/wallets/$ANA_WALLET/withdrawals \
  -H "Authorization: Bearer $ANA" -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
  -d '{"amount": "1500.00", "destination": "CBU 0170099220000067797370"}' | jq -r .id)

scripts/provider.sh settle "$WITHDRAWAL" COMPLETED   # or FAILED: the money returns to the wallet
curl -s localhost:8080/api/v1/withdrawals/$WITHDRAWAL -H "Authorization: Bearer $ANA" | jq
```

**See the history** of the wallet, newest first: the cash-in, the transfer and the withdrawal.

```bash
curl -s localhost:8080/api/v1/wallets/$ANA_WALLET/entries -H "Authorization: Bearer $ANA" | jq
```

**Act as an administrator.** Find a wallet by its account number and block its debits; after that,
the customer can still receive money but cannot send or withdraw it (`422 WALLET_CANNOT_SEND`).

```bash
ADMIN=$(curl -s -X POST localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email": "admin@example.com", "password": "admin-dev-example"}' | jq -r .accessToken)

curl -s "localhost:8080/api/v1/admin/wallets?accountNumber=$ANA_ACCOUNT" -H "Authorization: Bearer $ADMIN" | jq
curl -s -X PUT localhost:8080/api/v1/admin/wallets/$ANA_WALLET/status -H "Authorization: Bearer $ADMIN" \
  -H 'Content-Type: application/json' -d '{"status": "DEBIT_BLOCKED", "reason": "Manual review"}' | jq
```

Every endpoint, with its parameters, examples and error codes, is in [API design](docs/04-api.md).

### 4. Try the API from Swagger UI

1. Open http://localhost:8080/swagger-ui.html.
2. Under **auth-controller**, open `POST /api/v1/auth/login`, click **Try it out** and send the
   administrator's credentials, or those of a customer you signed up:
   ```json
   { "email": "admin@example.com", "password": "admin-dev-example" }
   ```
3. Copy the `accessToken` value from the response.
4. Click **Authorize** (top right), paste the token **without** typing `Bearer` before it, and confirm.
5. You can now call the endpoints of that role: an administrator uses `/api/v1/admin/...`, a customer
   everything else.

The access token lasts 15 minutes: when it expires, log in again. Webhooks need a signature, so send
them with `scripts/provider.sh` rather than from Swagger UI.

### 5. Simulate the payment provider

`scripts/provider.sh` signs and sends the provider's webhooks with the development example secret:

```bash
scripts/provider.sh cash-in 7310582940 ARS 1500.50          # account number, currency, amount
scripts/provider.sh cash-in 7310582940 ARS 1500.50 PRV-001  # with an explicit provider reference
scripts/provider.sh settle <withdrawal-id> COMPLETED        # paid out
scripts/provider.sh settle <withdrawal-id> FAILED           # money back to the wallet
```

- Sending the same cash-in reference again returns the original result without crediting the wallet
  twice.
- Repeating a settlement needs the same reference (the third argument); another outcome or reference
  is rejected.
- A withdrawal nobody settles is cancelled 24 hours after its payout was accepted, and its money
  returns to the wallet.
- `MYPOCKET_URL` and `MYPOCKET_PROVIDER_WEBHOOK_SECRET` override the target and the secret.

### 6. Trigger the fraud detector

The fraud detector reads every transfer and blocks the debits of a wallet that sends more than 10
transfers within one minute. Make Bruno send 12 small transfers to Ana (it uses `$BRUNO` and
`$ANA_ACCOUNT` from step 3):

```bash
BRUNO_WALLET=$(curl -s localhost:8080/api/v1/wallets -H "Authorization: Bearer $BRUNO" | jq -r '.[0].id')
for i in $(seq 12); do
  curl -s -o /dev/null -w '%{http_code} ' -X POST localhost:8080/api/v1/transfers -H "Authorization: Bearer $BRUNO" \
    -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
    -d "{\"sourceWalletId\": \"$BRUNO_WALLET\", \"destinationAccountNumber\": \"$ANA_ACCOUNT\", \"amount\": \"1.00\"}"
  sleep 0.3
done; echo

curl -s localhost:8080/api/v1/wallets/$BRUNO_WALLET -H "Authorization: Bearer $BRUNO" | jq .status   # "DEBIT_BLOCKED"
docker compose logs fraud-detector | grep 'Fraud alert'
```

- The 11th transfer raises the alert, and wallet-core blocks the wallet's debits within a moment: the
  last transfers answer `201` or `422` (`WALLET_CANNOT_SEND`), depending on how fast that happens.
- The detector raises one alert per wallet per minute, and keeps its counts in memory only: after a
  restart they start empty.
- An administrator lifts the restriction with `PUT /api/v1/admin/wallets/{walletId}/status` (step 3).

### 7. Send a fraud alert by hand

You can also play the detector's part: publish a `FraudAlertTriggered` event to the
`fraud.alerts` topic with the Kafka console producer. This one freezes Ana's wallet (it uses
`$ANA_WALLET` from step 3):

```bash
echo '{"eventId": "'$(uuidgen)'", "type": "FraudAlertTriggered", "version": 1, "occurredAt": "2026-12-04T12:00:00Z", "payload": {"walletId": "'$ANA_WALLET'", "requestedStatus": "FROZEN", "rule": "MANUAL_TEST", "detail": "sent by hand"}}' \
  | docker compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic fraud.alerts

curl -s "localhost:8080/api/v1/admin/wallets?accountNumber=$ANA_ACCOUNT" -H "Authorization: Bearer $ADMIN" | jq '.[0].status'
```

- An alert only makes a wallet more restrictive (`ACTIVE` < `DEBIT_BLOCKED` < `FROZEN`) and has no
  effect on a closed one. Only an administrator lifts a restriction.
- Sending the same message again changes nothing, even after an administrator lifted the restriction:
  alerts are recognised by their `eventId`.
- An alert that does not follow the [event contract](docs/04-api.md) is logged and discarded.

### 8. Stop and start from scratch

- **Stop:** `Ctrl+C` in the terminal where the platform runs, or `docker compose stop`. The data is
  kept for the next time.
- **Start from scratch:** `docker compose down -v` deletes the local database. On the next start, only
  the administrator exists.

### 9. Run the tests

```bash
./mvnw verify
```

It runs the format check and all the unit and integration tests. Integration tests use a real
PostgreSQL and Kafka through [Testcontainers](https://testcontainers.com/), so **Docker must be running**. To
format the code: `./mvnw -pl services/wallet-core,services/fraud-detector spotless:apply`.

### 10. Run the services from the sources

To change the code, run PostgreSQL and Kafka in Docker and the services with the Maven wrapper
(wallet-core with the development profile, same credentials and URLs as above), each in its own
terminal:

```bash
docker compose up -d postgres kafka
./mvnw -pl services/wallet-core spring-boot:run
MYPOCKET_KAFKA_BOOTSTRAP_SERVERS=localhost:9094 ./mvnw -pl services/fraud-detector spring-boot:run
```

On Windows, use `mvnw.cmd`. If the whole platform is running, stop it first with `docker compose stop`.

### Common problems

| Symptom | Cause and fix |
|---------|---------------|
| `Cannot connect to the Docker daemon` | Docker is not running. Open Docker Desktop (or start the service) and check with `docker info`. |
| `port is already allocated` or `Address already in use` | Another process uses port `5432`, `8080` or `9094`, for example a locally installed PostgreSQL. Stop it before starting. |
| `release version 25 not supported`, or another Java version error | Another JDK is active. Install JDK 25 and check with `java -version`; if you have several, set `JAVA_HOME` to point to 25. |
| `401 UNAUTHORIZED` | The token is missing or expired. Log in again. |
| `403 FORBIDDEN` | The token belongs to the other role: administrators cannot use customer endpoints, and customers cannot use `/admin`. |
| `401 INVALID_SIGNATURE` from `provider.sh` | The platform uses another webhook secret. Set `MYPOCKET_PROVIDER_WEBHOOK_SECRET` to the same value. |
| `409 IDEMPOTENCY_KEY_REUSED` | The `Idempotency-Key` was already used with another body. Use a new key for each new operation. |

## Documentation

The full documentation is in [`docs/`](docs/README.md), which starts with a one-page overview with
diagrams:

- [Vision and scope](docs/01-vision-and-scope.md)
- [Architecture](docs/02-architecture.md)
- [Domain model and business rules](docs/03-domain-model.md)
- [API design](docs/04-api.md)
- [Security](docs/05-security.md)
- [Quality and workflow](docs/06-quality-and-workflow.md)
- [Roadmap](docs/07-roadmap.md)
- [AI-assisted development](docs/08-ai-assisted-development.md)
- [Architecture decision records (ADR)](docs/adr/)
- [Changelog](CHANGELOG.md)

## Project status

Development goes through phases ([roadmap](docs/07-roadmap.md)). The current version is `0.7.0`.

| Version | Scope | Status |
|---------|-------|:------:|
| 0.1.0 · Foundation | Users, authentication and wallets | ✅ Done |
| 0.2.0 · Ledger | Double-entry ledger and signed cash-ins | ✅ Done |
| 0.3.0 · Transfers | Idempotent P2P transfers under concurrency | ✅ Done |
| 0.4.0 · Withdrawals | Withdrawals with limits, payout retries and confirmed cancellation | ✅ Done |
| 0.5.0 · Wallet lifecycle | Restrictions, closing and replacement wallets | ✅ Done |
| 0.6.0 · Events | Transactional outbox and Kafka | ✅ Done |
| 0.7.0 · Fraud detector | Second service with real-time rules | ✅ Done |
| 0.8.0 · Observability | Metrics, Prometheus and Grafana | ⏳ Next |
| 1.0.0 · Release | Full platform and final review | ⏳ Planned |

## License

Distributed under the [MIT license](LICENSE).
