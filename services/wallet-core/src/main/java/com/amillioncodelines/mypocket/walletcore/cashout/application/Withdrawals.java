package com.amillioncodelines.mypocket.walletcore.cashout.application;

import com.amillioncodelines.mypocket.walletcore.cashout.domain.Withdrawal;
import com.amillioncodelines.mypocket.walletcore.cashout.infrastructure.WithdrawalRepository;
import com.amillioncodelines.mypocket.walletcore.idempotency.application.Idempotency;
import com.amillioncodelines.mypocket.walletcore.idempotency.application.IdempotencyKeyReusedException;
import com.amillioncodelines.mypocket.walletcore.idempotency.application.IdempotentOperation;
import com.amillioncodelines.mypocket.walletcore.ledger.application.Ledger;
import com.amillioncodelines.mypocket.walletcore.ledger.domain.TransactionType;
import com.amillioncodelines.mypocket.walletcore.rejection.application.RejectedOperations;
import com.amillioncodelines.mypocket.walletcore.rejection.domain.RejectedOperation;
import com.amillioncodelines.mypocket.walletcore.shared.api.ApiException;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Money;
import com.amillioncodelines.mypocket.walletcore.wallet.application.LimitExceededException;
import com.amillioncodelines.mypocket.walletcore.wallet.application.OperationLimits;
import com.amillioncodelines.mypocket.walletcore.wallet.application.SystemWallets;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletCannotSendException;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletNotFoundException;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class Withdrawals {

    private static final String REJECTED_METRIC = "mypocket.withdrawal.rejected";
    private static final Logger log = LoggerFactory.getLogger(Withdrawals.class);

    /** What identifies a withdrawal request (I4): parsed values, the amount with scale 2. */
    public record Command(UUID walletId, BigDecimal amount, String destination) {}

    private final Idempotency idempotency;
    private final Ledger ledger;
    private final WalletRepository wallets;
    private final SystemWallets systemWallets;
    private final WithdrawalRepository withdrawals;
    private final OperationLimits limits;
    private final RejectedOperations rejectedOperations;
    private final Clock clock;
    private final ZoneId platformZone;
    private final ApplicationEventPublisher events;
    private final MeterRegistry meters;

    Withdrawals(
            Idempotency idempotency,
            Ledger ledger,
            WalletRepository wallets,
            SystemWallets systemWallets,
            WithdrawalRepository withdrawals,
            OperationLimits limits,
            RejectedOperations rejectedOperations,
            Clock clock,
            @Value("${mypocket.time-zone}") ZoneId platformZone,
            ApplicationEventPublisher events,
            MeterRegistry meters) {
        this.idempotency = idempotency;
        this.ledger = ledger;
        this.wallets = wallets;
        this.systemWallets = systemWallets;
        this.withdrawals = withdrawals;
        this.limits = limits;
        this.rejectedOperations = rejectedOperations;
        this.clock = clock;
        this.platformZone = platformZone;
        this.events = events;
        this.meters = meters;
    }

    public Idempotency.Response request(UUID userId, String idempotencyKey, Command command) {
        try {
            return idempotency.execute(
                    userId,
                    idempotencyKey,
                    IdempotentOperation.WITHDRAWAL,
                    command,
                    HttpStatus.ACCEPTED,
                    () -> withdraw(userId, command));
        } catch (IdempotencyKeyReusedException notABusinessRejection) {
            throw notABusinessRejection;
        } catch (ApiException rejection) {
            // CO1: the destination is never logged nor recorded.
            log.warn(
                    "Withdrawal rejected: reason={}, userId={}, walletId={}",
                    rejection.code(),
                    userId,
                    command.walletId());
            meters.counter(REJECTED_METRIC, "reason", rejection.code()).increment();
            rejectedOperations.record(now -> RejectedOperation.withdrawal(
                    rejection.code(),
                    userId,
                    command.walletId(),
                    command.amount(),
                    // Closed wallets included: the record keeps the currency of whatever wallet was named.
                    wallets.findByIdAndOwnerId(command.walletId(), userId)
                            .map(wallet -> wallet.currency())
                            .orElse(null),
                    now));
            throw rejection;
        }
    }

    /** Runs inside the idempotency transaction, so a rejection leaves nothing behind (I6). */
    private WithdrawalView withdraw(UUID userId, Command command) {
        var walletId = wallets.findOpenByIdAndOwnerId(command.walletId(), userId)
                .orElseThrow(WalletNotFoundException::new)
                .id();
        var wallet = ledger.lockCustomerWallets(walletId).get(walletId);
        if (!wallet.status().canSend()) {
            throw new WalletCannotSendException();
        }
        var money = new Money(command.amount(), wallet.currency());
        if (money.amount().compareTo(limits.perOperation(wallet.currency())) > 0) {
            throw new LimitExceededException();
        }
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        // Read under the wallet lock, so concurrent withdrawals cannot both fit in what is left of the day.
        var startOfDay = LocalDate.ofInstant(now, platformZone)
                .atStartOfDay(platformZone)
                .toInstant();
        var withdrawnToday = withdrawals.withdrawnSince(walletId, startOfDay);
        if (withdrawnToday.add(money.amount()).compareTo(limits.dailyWithdrawal(wallet.currency())) > 0) {
            throw new DailyLimitExceededException();
        }
        var withdrawal = withdrawals.save(Withdrawal.request(walletId, money, command.destination(), now));
        // The withdrawal id is the reference of its ledger transactions; the unique reference posts each one once.
        ledger.move(
                TransactionType.WITHDRAWAL,
                money,
                withdrawal.id().toString(),
                walletId,
                systemWallets.id(SystemPurpose.WITHDRAWALS_IN_TRANSIT, wallet.currency()));
        events.publishEvent(new WithdrawalRequested(withdrawal.id(), withdrawal.nextAttemptAt()));
        return WithdrawalView.of(withdrawal);
    }
}
