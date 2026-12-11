package com.amillioncodelines.mypocket.walletcore.cashout.infrastructure;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.TimeGauge;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/** O6: withdrawals waiting for their settlement, read from the database each time the metrics are read. */
@Component
class WithdrawalMetrics {

    WithdrawalMetrics(WithdrawalRepository withdrawals, Clock clock, MeterRegistry meters) {
        Gauge.builder("mypocket.withdrawal.pending", withdrawals, WithdrawalRepository::countPending)
                .register(meters);
        TimeGauge.builder(
                        "mypocket.withdrawal.pending.age",
                        withdrawals,
                        TimeUnit.MILLISECONDS,
                        repository -> repository
                                .oldestPending()
                                .map(oldest -> Math.max(
                                        0,
                                        Duration.between(oldest, clock.instant())
                                                .toMillis()))
                                .orElse(0L))
                .register(meters);
    }
}
