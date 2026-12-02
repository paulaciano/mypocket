package com.amillioncodelines.mypocket.walletcore.wallet.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

record StatusChangeRequest(
        // W5: administrators never close a wallet; only its owner does (W8).
        @NotNull @Pattern(regexp = "ACTIVE|DEBIT_BLOCKED|FROZEN", message = "must be ACTIVE, DEBIT_BLOCKED or FROZEN")
        String status,

        @NotBlank @Size(max = 200) String reason) {}
