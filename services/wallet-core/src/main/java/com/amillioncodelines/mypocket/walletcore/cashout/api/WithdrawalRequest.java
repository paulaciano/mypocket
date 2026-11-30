package com.amillioncodelines.mypocket.walletcore.cashout.api;

import com.amillioncodelines.mypocket.walletcore.shared.domain.AcceptableAmount;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

record WithdrawalRequest(
        @NotNull @AcceptableAmount String amount,

        // CO1: an external account identifier with at least one letter or digit.
        @NotNull
        @Pattern(
                regexp = "(?=.*[A-Za-z0-9])[A-Za-z0-9 ._:-]{1,100}",
                message = "must have 1 to 100 letters, digits, spaces or . _ : -")
        String destination) {}
