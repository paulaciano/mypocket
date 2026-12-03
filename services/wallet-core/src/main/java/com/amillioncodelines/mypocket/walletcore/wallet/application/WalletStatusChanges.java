package com.amillioncodelines.mypocket.walletcore.wallet.application;

import com.amillioncodelines.mypocket.walletcore.wallet.domain.ChangedBy;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatusChange;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletStatusChangeRepository;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletStatusChanges {

    private static final Logger log = LoggerFactory.getLogger(WalletStatusChanges.class);

    private final WalletRepository wallets;
    private final WalletStatusChangeRepository changes;
    private final Clock clock;

    WalletStatusChanges(WalletRepository wallets, WalletStatusChangeRepository changes, Clock clock) {
        this.wallets = wallets;
        this.changes = changes;
        this.clock = clock;
    }

    /** W5, W7, W9, W13. */
    @Transactional
    public Wallet setByAdmin(UUID adminId, UUID walletId, WalletStatus status, String reason) {
        if (status == WalletStatus.CLOSED) {
            throw new IllegalArgumentException("Administrators do not close wallets");
        }
        // Locked like the ledger locks it, so the change waits for operations in flight on this wallet.
        // First read of the wallet in this transaction, so the locked instance is current.
        var wallet = wallets.lockCustomerWallets(List.of(walletId)).stream()
                .findFirst()
                .orElseThrow(WalletNotFoundException::new);
        var previous = wallet.status();
        if (previous == WalletStatus.CLOSED) {
            throw new WalletClosedException();
        }
        if (previous == status) {
            return wallet;
        }
        wallet.changeStatus(status);
        changes.save(
                new WalletStatusChange(walletId, previous, status, reason, ChangedBy.ADMIN, adminId, clock.instant()));
        // The reason is free text and may carry personal data: it is not logged (W14).
        log.info("Wallet {} status changed from {} to {} by administrator {}", walletId, previous, status, adminId);
        return wallet;
    }
}
