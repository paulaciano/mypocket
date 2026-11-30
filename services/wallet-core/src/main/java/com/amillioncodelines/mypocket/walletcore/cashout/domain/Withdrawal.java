package com.amillioncodelines.mypocket.walletcore.cashout.domain;

import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "withdrawals")
public class Withdrawal {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "wallet_id", nullable = false, updatable = false)
    private UUID walletId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Currency currency;

    @Column(nullable = false, updatable = false)
    private BigDecimal amount;

    /** CO1: financial data of the customer; never logged. */
    @Column(nullable = false, updatable = false)
    private String destination;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private WithdrawalStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "settled_at")
    private Instant settledAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "payout_state", nullable = false)
    private PayoutState payoutState;

    @Column(name = "payout_attempts", nullable = false)
    private int payoutAttempts;

    /** When the next payout step is due; {@code null} while waiting for the provider. */
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Column(name = "payout_accepted_at")
    private Instant payoutAcceptedAt;

    protected Withdrawal() {}

    private Withdrawal(UUID walletId, Money money, String destination, Instant createdAt) {
        this.walletId = walletId;
        this.currency = money.currency();
        this.amount = money.amount();
        this.destination = destination;
        this.status = WithdrawalStatus.PENDING;
        this.createdAt = createdAt;
        this.payoutState = PayoutState.TO_REQUEST;
        this.nextAttemptAt = createdAt;
    }

    /**
     * CO5, CO10: the withdrawal starts {@code PENDING}, with its payout due at once; its money is moved to transit
     * by the caller.
     */
    public static Withdrawal request(UUID walletId, Money money, String destination, Instant now) {
        return new Withdrawal(walletId, money, destination, now);
    }

    /** CO10: the provider accepted the payout and has to settle it. */
    public void payoutAccepted(Instant now) {
        requirePayoutState(PayoutState.TO_REQUEST);
        payoutAttempts++;
        payoutState = PayoutState.REQUESTED;
        payoutAcceptedAt = now;
        nextAttemptAt = null;
    }

    /** CO11: the request failed and is tried again at {@code nextAttempt}. */
    public void payoutFailed(Instant nextAttempt) {
        requirePayoutState(PayoutState.TO_REQUEST);
        payoutAttempts++;
        nextAttemptAt = nextAttempt;
    }

    /** CO12: the request could not be delivered within its retry window; the payout has to be cancelled. */
    public void payoutUndelivered(Instant now) {
        requirePayoutState(PayoutState.TO_REQUEST);
        payoutAttempts++;
        payoutState = PayoutState.CANCELLATION_REQUESTED;
        nextAttemptAt = now;
    }

    private void requirePayoutState(PayoutState expected) {
        if (status != WithdrawalStatus.PENDING || payoutState != expected) {
            throw new IllegalStateException("Payout is " + status + "/" + payoutState + ", expected " + expected);
        }
    }

    public UUID id() {
        return id;
    }

    public UUID walletId() {
        return walletId;
    }

    public Money money() {
        return new Money(amount, currency);
    }

    public String destination() {
        return destination;
    }

    public WithdrawalStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant settledAt() {
        return settledAt;
    }

    public PayoutState payoutState() {
        return payoutState;
    }

    public int payoutAttempts() {
        return payoutAttempts;
    }

    public Instant nextAttemptAt() {
        return nextAttemptAt;
    }

    public Instant payoutAcceptedAt() {
        return payoutAcceptedAt;
    }
}
