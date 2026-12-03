package com.amillioncodelines.mypocket.walletcore.events.application;

/** Published when an event is written to the outbox; the relay starts a pass after the commit. */
record OutboxEventWritten() {}
