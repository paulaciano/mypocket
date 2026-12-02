package com.amillioncodelines.mypocket.walletcore.cashout.application;

import java.time.Instant;
import java.util.UUID;

/**
 * Runs the next payout step of a withdrawal once, at a given time (ADR-0011). A withdrawal has at most one pending
 * step: scheduling another one replaces it.
 */
public interface PayoutTimer {

    void schedule(UUID withdrawalId, Instant at, Runnable step);
}
