package com.amillioncodelines.mypocket.walletcore.events.infrastructure;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.TimeGauge;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/** O5: events still waiting to be published, read from the database each time the metrics are read. */
@Component
class OutboxMetrics {

    OutboxMetrics(OutboxEventRepository outbox, Clock clock, MeterRegistry meters) {
        Gauge.builder("mypocket.outbox.pending", outbox, OutboxEventRepository::countPending)
                .register(meters);
        TimeGauge.builder(
                        "mypocket.outbox.pending.age",
                        outbox,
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
