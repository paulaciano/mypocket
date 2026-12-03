package com.amillioncodelines.mypocket.walletcore.events.application;

import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import java.util.UUID;

/** Payload of the {@code TransferCompleted} event, as documented in the API design. */
public record TransferCompleted(
        UUID transferId, UUID sourceWalletId, UUID destinationWalletId, Currency currency, String amount) {}
