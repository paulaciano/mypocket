package com.amillioncodelines.mypocket.walletcore.ledger.application;

import com.amillioncodelines.mypocket.walletcore.ledger.domain.TransactionType;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Money;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** O1: counts each money movement and its amount once its transaction commits. */
@Component
class LedgerMetrics {

    static final String AMOUNT_METRIC = "mypocket.transactions.amount";

    private final MeterRegistry meters;

    LedgerMetrics(MeterRegistry meters) {
        this.meters = meters;
        // Present from the start: Prometheus does not see the first increase of a series that appears with it.
        for (var type : TransactionType.values()) {
            for (var currency : Currency.values()) {
                amounts(type, currency);
            }
        }
    }

    @TransactionalEventListener
    void moved(MoneyMoved movement) {
        Money money = movement.money();
        amounts(movement.type(), money.currency()).record(money.amount().doubleValue());
    }

    private DistributionSummary amounts(TransactionType type, Currency currency) {
        return meters.summary(AMOUNT_METRIC, "type", type.name(), "currency", currency.name());
    }
}
