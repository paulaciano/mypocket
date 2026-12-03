package com.amillioncodelines.mypocket.walletcore.wallet.application;

import com.amillioncodelines.mypocket.walletcore.shared.api.ApiException;
import org.springframework.http.HttpStatus;

public class BalanceNotZeroException extends ApiException {

    public BalanceNotZeroException() {
        super(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "BALANCE_NOT_ZERO",
                "Balance not zero",
                "Withdraw or transfer the balance before closing the wallet.");
    }
}
