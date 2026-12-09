package com.amillioncodelines.mypocket.frauddetector.rate;

import java.time.Instant;
import java.util.UUID;

/** More transfers of one wallet within one window than allowed (F1); {@code at} is the transfer that showed it. */
public record Burst(UUID walletId, int transfers, Instant at) {}
