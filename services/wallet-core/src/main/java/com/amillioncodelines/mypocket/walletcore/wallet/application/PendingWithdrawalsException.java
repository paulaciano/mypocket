package com.amillioncodelines.mypocket.walletcore.wallet.application;

import com.amillioncodelines.mypocket.walletcore.shared.api.ApiException;
import org.springframework.http.HttpStatus;

public class PendingWithdrawalsException extends ApiException {

    public PendingWithdrawalsException() {
        super(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "PENDING_WITHDRAWALS",
                "Pending withdrawals",
                "The wallet has withdrawals in progress; close it once they are settled.");
    }
}
