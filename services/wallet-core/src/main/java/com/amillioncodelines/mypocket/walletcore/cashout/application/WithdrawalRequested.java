package com.amillioncodelines.mypocket.walletcore.cashout.application;

import java.time.Instant;
import java.util.UUID;

/** Published inside the withdrawal transaction; its payout is requested once that transaction commits (CO10). */
record WithdrawalRequested(UUID withdrawalId, Instant payoutDueAt) {}
