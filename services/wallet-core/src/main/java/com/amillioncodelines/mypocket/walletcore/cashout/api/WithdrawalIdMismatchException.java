package com.amillioncodelines.mypocket.walletcore.cashout.api;

import com.amillioncodelines.mypocket.walletcore.shared.api.ApiException;
import org.springframework.http.HttpStatus;

class WithdrawalIdMismatchException extends ApiException {

    WithdrawalIdMismatchException() {
        super(
                HttpStatus.BAD_REQUEST,
                "WITHDRAWAL_ID_MISMATCH",
                "Withdrawal id mismatch",
                "The withdrawal id in the body does not match the one in the path.");
    }
}
