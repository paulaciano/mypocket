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

    protected Withdrawal() {}

    private Withdrawal(UUID walletId, Money money, String destination, Instant createdAt) {
        this.walletId = walletId;
        this.currency = money.currency();
        this.amount = money.amount();
        this.destination = destination;
        this.status = WithdrawalStatus.PENDING;
        this.createdAt = createdAt;
    }

    /** CO5: the withdrawal starts {@code PENDING}; its money is moved to transit by the caller. */
    public static Withdrawal request(UUID walletId, Money money, String destination, Instant now) {
        return new Withdrawal(walletId, money, destination, now);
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
}
