package com.amillioncodelines.mypocket.walletcore.cashout.api;

import com.amillioncodelines.mypocket.walletcore.cashout.domain.SettlementOutcome;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

record SettlementRequest(
        @NotNull SettlementOutcome outcome,

        // Provider identifiers only: no spaces or control characters, so they are safe to log.
        @NotNull @Pattern(regexp = "[A-Za-z0-9._:-]{1,100}", message = "must have 1 to 100 letters, digits or . _ : -")
        String reference) {}
