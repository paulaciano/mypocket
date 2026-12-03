package com.amillioncodelines.mypocket.walletcore.wallet.application;

import com.amillioncodelines.mypocket.walletcore.shared.api.ApiException;
import org.springframework.http.HttpStatus;

public class WalletNotClosedException extends ApiException {

    public WalletNotClosedException() {
        super(HttpStatus.CONFLICT, "WALLET_NOT_CLOSED", "Wallet not closed", "Only a closed wallet can be replaced.");
    }
}
