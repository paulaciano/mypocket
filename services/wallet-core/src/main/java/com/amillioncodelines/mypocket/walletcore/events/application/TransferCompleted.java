package com.amillioncodelines.mypocket.walletcore.events.application;

import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import java.util.UUID;

public record TransferCompleted(
        UUID transferId, UUID sourceWalletId, UUID destinationWalletId, Currency currency, String amount) {}
