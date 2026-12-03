package com.amillioncodelines.mypocket.walletcore.wallet.application;

import com.amillioncodelines.mypocket.walletcore.shared.api.ApiException;
import org.springframework.http.HttpStatus;

public class WalletNotActiveException extends ApiException {

    public WalletNotActiveException() {
        super(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "WALLET_NOT_ACTIVE",
                "Wallet not active",
                "Only an active wallet can be closed.");
    }
}
