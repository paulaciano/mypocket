# ADR-0006: Transactional outbox with a relay triggered after commit

- **Status:** Accepted
- **Date:** 2026-11-20

## Context

After a transfer commits, a `TransferCompleted` event must reach Kafka. Writing to the database and
publishing to Kafka are two systems: publishing inside the transaction can emit events for
transactions that later roll back, and publishing after commit can lose the event if the process
crashes in between (dual write). Kafka can also be unavailable for a while, and transfers must not
wait for it.

## Decision

- The event is inserted into an `outbox_events` table **in the same transaction** as the money
  movement (E1).
- **A relay inside wallet-core publishes the pending events in creation order**, with the wallet id as
  key, waits for the broker acknowledgement and marks each one as published (E2, E3).
- **The relay runs when there is something to publish, not periodically.** A pass starts right after a
  transaction that wrote an event commits, and once when the application starts, so a restart loses
  nothing. A pass keeps publishing until no event is pending.
- **One pass at a time across all instances.** A pass holds a PostgreSQL advisory lock while it runs,
  so events of the same wallet are never published by two instances out of order (E3). A pass that
  finds the lock taken tries again a second later, so an event committed while another pass was
  finishing is not left waiting.
- **If Kafka does not answer, the pass is retried with exponential backoff** (about 1 s, doubling, at
  most 1 minute apart), with no time limit: events wait in the table and money operations go on (E5).
- Delivery is at least once. Every event has a unique `eventId` and consumers deduplicate by it.
- The relay is written explicitly (no framework), so the pattern is visible and testable.

## Alternatives considered

- **A relay that polls the table every fraction of a second:** simplest, but queries the database all
  the time even when there is nothing to publish.
- **Several relays in parallel with `FOR UPDATE SKIP LOCKED`:** more throughput, but two instances can
  publish events of the same wallet out of order.
- **Change data capture (Debezium):** no polling and lower latency, but adds Kafka Connect and its
  operation to the platform.
- **Framework-provided event publication registry:** less code, but hides the mechanism behind
  framework conventions.
- **Publish directly after commit, without the table:** simplest, but loses events on crashes and
  while Kafka is down.

## Consequences

- Events reach Kafka right after their transaction commits while Kafka is available. During an
  outage they wait in the table and go out, in order, when it is back.
- A single pass at a time limits throughput to one publisher, which is far above what the platform
  needs.
- Duplicates are possible after a crash between publish and mark; consumers must be idempotent.
- Published rows are kept; cleanup can be added if the table size becomes relevant.
