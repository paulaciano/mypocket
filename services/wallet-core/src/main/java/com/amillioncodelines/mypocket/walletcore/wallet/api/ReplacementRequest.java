package com.amillioncodelines.mypocket.walletcore.wallet.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

record ReplacementRequest(
        @NotBlank
        @Size(max = 200)
        @Pattern(
                regexp = "[^\\p{Cc}\\p{Cf}\\p{Cs}\\p{Zl}\\p{Zp}]*",
                message = "must not contain control or formatting characters")
        String reason) {}
