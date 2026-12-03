package com.amillioncodelines.mypocket.walletcore.wallet.application;

import com.amillioncodelines.mypocket.walletcore.shared.api.ApiException;
import org.springframework.http.HttpStatus;

public class WalletAlreadyOpenException extends ApiException {

    public WalletAlreadyOpenException() {
        super(
                HttpStatus.CONFLICT,
                "WALLET_ALREADY_OPEN",
                "Wallet already open",
                "The customer already has an open wallet in this currency.");
    }
}
