package com.amillioncodelines.mypocket.walletcore.wallet.application;

import com.amillioncodelines.mypocket.walletcore.shared.api.ApiException;
import org.springframework.http.HttpStatus;

public class WalletClosedException extends ApiException {

    public WalletClosedException() {
        super(HttpStatus.CONFLICT, "WALLET_CLOSED", "Wallet closed", "A closed wallet cannot change its status.");
    }
}
