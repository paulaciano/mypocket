package com.amillioncodelines.mypocket.walletcore.cashout.application;

import com.amillioncodelines.mypocket.walletcore.shared.api.ApiException;
import org.springframework.http.HttpStatus;

public class DailyLimitExceededException extends ApiException {

    public DailyLimitExceededException() {
        super(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "DAILY_LIMIT_EXCEEDED",
                "Daily limit exceeded",
                "The amount exceeds what the wallet can still withdraw today.");
    }
}
