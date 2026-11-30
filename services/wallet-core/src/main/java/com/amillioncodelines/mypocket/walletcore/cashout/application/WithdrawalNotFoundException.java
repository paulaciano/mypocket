package com.amillioncodelines.mypocket.walletcore.cashout.application;

import com.amillioncodelines.mypocket.walletcore.shared.api.ApiException;
import org.springframework.http.HttpStatus;

public class WithdrawalNotFoundException extends ApiException {

    public WithdrawalNotFoundException() {
        super(HttpStatus.NOT_FOUND, "WITHDRAWAL_NOT_FOUND", "Withdrawal not found", "The withdrawal does not exist.");
    }
}
