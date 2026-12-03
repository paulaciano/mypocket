package com.amillioncodelines.mypocket.walletcore.wallet.application;

import com.amillioncodelines.mypocket.walletcore.wallet.domain.ChangedBy;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatusChange;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletStatusChangeRepository;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletClosing {

    private static final Logger log = LoggerFactory.getLogger(WalletClosing.class);

    private final WalletRepository wallets;
    private final PendingWithdrawals pendingWithdrawals;
    private final WalletStatusChangeRepository changes;
    private final EntityManager entityManager;
    private final Clock clock;

    WalletClosing(
            WalletRepository wallets,
            PendingWithdrawals pendingWithdrawals,
            WalletStatusChangeRepository changes,
            EntityManager entityManager,
            Clock clock) {
        this.wallets = wallets;
        this.pendingWithdrawals = pendingWithdrawals;
        this.changes = changes;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    /** W8, W9, W13: closing an already closed wallet changes nothing, so a retry is safe. */
    @Transactional
    public void close(UUID ownerId, UUID walletId) {
        var owned = wallets.findByIdAndOwnerId(walletId, ownerId).orElseThrow(WalletNotFoundException::new);
        // Under the lock the ledger takes, so no operation in flight can add money or a withdrawal between the
        // checks and the close. The lock query hands back the instance read above: refreshed, it is current.
        var wallet = wallets.lockCustomerWallets(List.of(owned.id())).getFirst();
        entityManager.refresh(wallet);
        if (wallet.status() == WalletStatus.CLOSED) {
            return;
        }
        if (wallet.status() != WalletStatus.ACTIVE) {
            throw new WalletNotActiveException();
        }
        if (wallet.balance().compareTo(BigDecimal.ZERO) != 0) {
            throw new BalanceNotZeroException();
        }
        if (pendingWithdrawals.existFor(walletId)) {
            throw new PendingWithdrawalsException();
        }
        wallet.changeStatus(WalletStatus.CLOSED);
        changes.save(new WalletStatusChange(
                walletId,
                WalletStatus.ACTIVE,
                WalletStatus.CLOSED,
                null,
                ChangedBy.CUSTOMER,
                ownerId,
                clock.instant()));
        log.info("Wallet {} closed by its owner", walletId);
    }
}
