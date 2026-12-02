package com.amillioncodelines.mypocket.walletcore.cashout.application;

import com.amillioncodelines.mypocket.walletcore.shared.api.ApiException;
import org.springframework.http.HttpStatus;

public class WithdrawalAlreadySettledException extends ApiException {

    public WithdrawalAlreadySettledException() {
        super(
                HttpStatus.CONFLICT,
                "WITHDRAWAL_ALREADY_SETTLED",
                "Withdrawal already settled",
                "The withdrawal was already settled with another outcome or reference.");
    }
}
