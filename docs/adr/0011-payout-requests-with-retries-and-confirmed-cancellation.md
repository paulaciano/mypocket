# ADR-0011: Payout requests with retries and confirmed cancellation

- **Status:** Accepted
- **Date:** 2026-11-30

## Context

A withdrawal moves the customer's money to `WITHDRAWALS_IN_TRANSIT` immediately (CO5). The payment
provider then has to be asked to pay it out, and later settles it through a signed webhook (CO6).
The provider is an external API: calls can fail or time out, and the process can stop between the
withdrawal and the call. Two outcomes are unacceptable: a withdrawal that is never requested, so the
money stays in transit forever, and money that leaves twice, paid by the provider and also returned
to the customer.

## Decision

- **No network call inside the withdrawal transaction.** The withdrawal is stored with its payout
  due at once, in the same transaction that reserves the money. Right after that transaction commits,
  the payout is requested from the provider, outside the customer's request.
- **Every call carries the withdrawal id as its idempotency key**, so the provider pays a withdrawal
  at most once however many times it is asked.
- **Retries with exponential backoff and jitter.** A failed request is retried after about 1 s, 2 s,
  4 s…, at most 10 minutes apart, for up to 6 hours. The jitter spreads out the retries of
  withdrawals that failed together.
- **Each next step is stored and scheduled, not polled.** The number of attempts and the time of the
  next step are saved with the withdrawal, and a one-off timer is set for that time. Nothing scans
  the withdrawals periodically. When an instance starts, it reads the pending steps once and sets
  their timers again, so a restart loses nothing.
- **One step at a time per withdrawal.** Each step locks the withdrawal row
  (`FOR UPDATE SKIP LOCKED`) and checks that the step is still due. Two instances, or a timer and a
  settlement webhook, never act on the same withdrawal at the same time. A timer that finds the
  withdrawal held by someone else, or its step not due yet, sets itself again for the stored time
  (at the earliest a second later), so no pending withdrawal is left without a timer. Each instance
  keeps at most one timer per withdrawal: a new one replaces the previous.
- **Agreed settlement deadline.** Once the provider accepts a payout it has 24 hours to settle it. A
  timer is set for the deadline when the payout is accepted.
- **Confirmed cancellation before returning money.** When the deadline passes, or the request could
  not be delivered within its retry window, the platform asks the provider to cancel the payout:
  - cancelled: the provider guarantees it will never pay it, and only then the money returns to the
    wallet (`FAILED`);
  - already paid: the withdrawal is completed (`COMPLETED`);
  - in progress, or no answer: the platform asks again 15 minutes later.
- All times are configurable. The provider API is simulated inside wallet-core: it accepts every
  payout and confirms every cancellation. Settlements are sent by the provider simulator script.

## Alternatives considered

- **Call the provider inside the withdrawal request:** the customer waits for the provider, and a
  crash between commit and call loses the request.
- **Retries kept only in memory:** simple, but a restart loses every pending retry and its money stays
  in transit.
- **A job that scans the withdrawals every few seconds:** durable, but it queries the database all
  the time even when there is nothing to do.
- **Publish a payout event to Kafka and call the provider from a consumer:** durable, but Kafka is
  the contract between the platform services (ADR-0002), not an integration channel.
- **Return the money when retries run out:** gives the money back sooner, but if the provider did
  receive the request and pays later, the money leaves twice.

## Consequences

- A withdrawal can stay `PENDING` for up to the settlement deadline plus the time the provider takes
  to confirm a cancellation; the customer's money is reserved meanwhile.
- While an instance is down, the steps it had scheduled wait until some instance starts again.
- The row stays locked while a step talks to the provider, so a settlement webhook arriving then
  waits, and answers `503 SERVICE_BUSY` if the provider takes longer than the lock timeout.
- The provider contract must offer an idempotent payout request keyed by the withdrawal id and an
  idempotent cancellation that either confirms or reports the payout as paid or in progress.
