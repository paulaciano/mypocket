package com.amillioncodelines.mypocket.walletcore.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.UuidGenerator;

/** One status change of a wallet (W13). Never updated or deleted. */
@Entity
@Immutable
@Table(name = "wallet_status_changes")
public class WalletStatusChange {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "wallet_id", nullable = false)
    private UUID walletId;

    /** {@code null} when the change opened the wallet. */
    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status")
    private WalletStatus previousStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_status", nullable = false)
    private WalletStatus newStatus;

    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "changed_by_role", nullable = false)
    private ChangedBy changedByRole;

    /** {@code null} when the fraud detector made the change. */
    @Column(name = "changed_by")
    private UUID changedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected WalletStatusChange() {}

    public WalletStatusChange(
            UUID walletId,
            WalletStatus previousStatus,
            WalletStatus newStatus,
            String reason,
            ChangedBy changedByRole,
            UUID changedBy,
            Instant createdAt) {
        this.walletId = walletId;
        this.previousStatus = previousStatus;
        this.newStatus = newStatus;
        this.reason = reason;
        this.changedByRole = changedByRole;
        this.changedBy = changedBy;
        this.createdAt = createdAt;
    }

    public UUID id() {
        return id;
    }

    public UUID walletId() {
        return walletId;
    }

    public WalletStatus previousStatus() {
        return previousStatus;
    }

    public WalletStatus newStatus() {
        return newStatus;
    }

    public String reason() {
        return reason;
    }

    public ChangedBy changedByRole() {
        return changedByRole;
    }

    public UUID changedBy() {
        return changedBy;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
