package com.amillioncodelines.mypocket.walletcore.transfer.application;

import com.amillioncodelines.mypocket.walletcore.ledger.application.Ledger;
import com.amillioncodelines.mypocket.walletcore.ledger.domain.TransactionType;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TransferQueries {

    private final Ledger ledger;
    private final WalletRepository wallets;

    TransferQueries(Ledger ledger, WalletRepository wallets) {
        this.ledger = ledger;
        this.wallets = wallets;
    }

    /**
     * Only the sender and the recipient see a transfer, each through their wallet while it is open; anyone else is
     * told it does not exist (S4, W10).
     */
    @Transactional(readOnly = true)
    public TransferView transferOf(UUID userId, UUID transferId) {
        var posted = ledger.find(TransactionType.TRANSFER, transferId).orElseThrow(TransferNotFoundException::new);
        var source = wallet(posted.debitedWalletId());
        var destination = wallet(posted.creditedWalletId());
        if (!seenThrough(source, userId) && !seenThrough(destination, userId)) {
            throw new TransferNotFoundException();
        }
        var transaction = posted.transaction();
        return Transfers.view(
                transaction.id(),
                source.accountNumber(),
                destination.accountNumber(),
                transaction.money(),
                transaction.description(),
                transaction.createdAt());
    }

    private static boolean seenThrough(Wallet wallet, UUID userId) {
        return userId.equals(wallet.ownerId()) && wallet.status() != WalletStatus.CLOSED;
    }

    private Wallet wallet(UUID id) {
        return wallets.findById(id).orElseThrow();
    }
}
