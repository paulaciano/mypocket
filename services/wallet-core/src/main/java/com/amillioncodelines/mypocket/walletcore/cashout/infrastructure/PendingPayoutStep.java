package com.amillioncodelines.mypocket.walletcore.cashout.infrastructure;

import java.time.Instant;
import java.util.UUID;

public record PendingPayoutStep(UUID withdrawalId, Instant dueAt) {}
