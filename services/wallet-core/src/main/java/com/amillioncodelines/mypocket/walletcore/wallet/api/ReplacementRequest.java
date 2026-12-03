package com.amillioncodelines.mypocket.walletcore.wallet.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

record ReplacementRequest(@NotBlank @Size(max = 200) String reason) {}
