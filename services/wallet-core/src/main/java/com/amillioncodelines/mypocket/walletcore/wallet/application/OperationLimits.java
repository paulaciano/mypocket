package com.amillioncodelines.mypocket.walletcore.wallet.application;

import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Per currency: maximum amount of one transfer or withdrawal (T5, CO3) and of a wallet's withdrawals per day (CO4). */
@ConfigurationProperties("mypocket.limits")
public record OperationLimits(Map<Currency, BigDecimal> perOperation, Map<Currency, BigDecimal> dailyWithdrawal) {

    public BigDecimal perOperation(Currency currency) {
        return limit(perOperation, "per-operation", currency);
    }

    public BigDecimal dailyWithdrawal(Currency currency) {
        return limit(dailyWithdrawal, "daily withdrawal", currency);
    }

    private static BigDecimal limit(Map<Currency, BigDecimal> limits, String name, Currency currency) {
        var limit = limits == null ? null : limits.get(currency);
        if (limit == null) {
            throw new IllegalStateException("No " + name + " limit configured for " + currency);
        }
        return limit;
    }
}
