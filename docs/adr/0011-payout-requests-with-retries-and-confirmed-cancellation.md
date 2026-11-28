# ADR-0011: Payout requests with retries and confirmed cancellation

- **Status:** Accepted
- **Date:** 2026-11-28

## Context

A withdrawal moves the customer's money to `WITHDRAWALS_IN_TRANSIT` immediately (CO5). The payment
provider then has to be asked to pay it out, and later settles it through a signed webhook (CO6).
The provider is an external API: calls can fail or time out, and the process can stop between the
withdrawal and the call. Two outcomes are unacceptable: a withdrawal that is never requested, so the
money stays in transit forever, and money that leaves twice, paid by the provider and also returned
to the customer.

## Decision

- **No network call inside the withdrawal transaction.** The withdrawal is stored with its payout
  still to be requested, in the same transaction that reserves the money.
- **A dispatcher in wallet-core** picks withdrawals whose payout is due with
  `SELECT … FOR UPDATE SKIP LOCKED`, so several instances never send the same request at the same
  time, and calls the provider. Every call carries the withdrawal id as its idempotency key, so the
  provider pays a withdrawal at most once however many times it is asked.
- **Retries with exponential backoff and jitter.** A failed request is retried after 1 s, 2 s, 4 s…,
  at most 10 minutes apart, for up to 6 hours. Attempts and the next attempt time are stored, so
  retries survive restarts.
- **Agreed settlement deadline.** Once the provider accepts a payout it has 24 hours to settle it.
- **Confirmed cancellation before returning money.** When the deadline passes, or the request could
  not be delivered within its retry window, the platform asks the provider to cancel the payout:
  - cancelled: the provider guarantees it will never pay it, and only then the money returns to the
    wallet (`FAILED`);
  - already paid: the withdrawal is completed (`COMPLETED`);
  - in progress: the platform asks again every 15 minutes.
- Every step locks the withdrawal row, so a settlement webhook and the dispatcher never apply two
  outcomes to the same withdrawal.
- All times are configurable. The provider API is simulated inside wallet-core: it accepts every
  payout and confirms every cancellation. Settlements are sent by the provider simulator script.

## Alternatives considered

- **Call the provider inside the withdrawal request, with in-memory retries:** simple, but a crash
  between commit and call loses the request, and the request thread holds resources while waiting.
- **Publish a payout event to Kafka and call the provider from a consumer:** durable, but Kafka is
  the contract between the platform services (ADR-0002), not an integration channel.
- **Return the money when retries run out:** gives the money back sooner, but if the provider did
  receive the request and pays later, the money leaves twice.

## Consequences

- A withdrawal can stay `PENDING` for up to the settlement deadline plus the time the provider takes
  to confirm a cancellation; the customer's money is reserved meanwhile.
- The provider contract must offer an idempotent payout request keyed by the withdrawal id and an
  idempotent cancellation that either confirms or reports the payout as paid or in progress.
