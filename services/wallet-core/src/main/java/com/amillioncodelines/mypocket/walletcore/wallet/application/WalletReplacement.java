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
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletReplacement {

    private static final Logger log = LoggerFactory.getLogger(WalletReplacement.class);

    private final WalletRepository wallets;
    private final WalletOpening opening;
    private final WalletStatusChangeRepository changes;
    private final Clock clock;

    WalletReplacement(
            WalletRepository wallets, WalletOpening opening, WalletStatusChangeRepository changes, Clock clock) {
        this.wallets = wallets;
        this.opening = opening;
        this.changes = changes;
        this.clock = clock;
    }

    /** W1, W12, W13: a new wallet, with a new account number, for the owner and currency of a closed one. */
    @Transactional
    public Wallet replace(UUID adminId, UUID closedWalletId, String reason) {
        // Locked, so two replacements of the same wallet run one after the other and the second sees the first.
        // First read of the wallet in this transaction, so the locked instance is current.
        var closed = wallets.lockCustomerWallets(List.of(closedWalletId)).stream()
                .findFirst()
                .orElseThrow(WalletNotFoundException::new);
        if (closed.status() != WalletStatus.CLOSED) {
            throw new WalletNotClosedException();
        }
        if (wallets.existsOpen(closed.ownerId(), closed.currency())) {
            throw new WalletAlreadyOpenException();
        }
        Wallet replacement;
        try {
            replacement = opening.openReplacement(closed.ownerId(), closed.currency());
        } catch (DataIntegrityViolationException ex) {
            // Another closed wallet of the same owner and currency was replaced at the same time.
            if (isOneOpenWalletViolation(ex)) {
                throw new WalletAlreadyOpenException();
            }
            throw ex;
        }
        changes.save(new WalletStatusChange(
                replacement.id(), null, WalletStatus.ACTIVE, reason, ChangedBy.ADMIN, adminId, clock.instant()));
        // The reason is free text and may carry personal data: it is not logged (W14).
        log.info(
                "Wallet {} opened by administrator {} to replace wallet {}", replacement.id(), adminId, closedWalletId);
        return replacement;
    }

    private static boolean isOneOpenWalletViolation(DataIntegrityViolationException ex) {
        return ex.getCause() instanceof ConstraintViolationException cve
                && "uk_wallets_owner_currency_open".equals(cve.getConstraintName());
    }
}
