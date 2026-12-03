package com.amillioncodelines.mypocket.walletcore.wallet.application;

import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletQueries {

    /** Open wallets first, by currency; then closed ones, newest first. */
    private static final Comparator<Wallet> OPEN_FIRST = (a, b) -> {
        var aClosed = a.status() == WalletStatus.CLOSED;
        var bClosed = b.status() == WalletStatus.CLOSED;
        if (aClosed != bClosed) {
            return aClosed ? 1 : -1;
        }
        return aClosed ? b.createdAt().compareTo(a.createdAt()) : a.currency().compareTo(b.currency());
    };

    private final WalletRepository wallets;

    WalletQueries(WalletRepository wallets) {
        this.wallets = wallets;
    }

    @Transactional(readOnly = true)
    public List<Wallet> walletsOf(UUID ownerId) {
        return wallets.findOpenByOwnerId(ownerId);
    }

    /**
     * Another customer's wallet, or a closed one, is reported as missing, so wallet ids cannot be probed (W10, S4).
     */
    @Transactional(readOnly = true)
    public Wallet walletOf(UUID ownerId, UUID walletId) {
        return wallets.findOpenByIdAndOwnerId(walletId, ownerId).orElseThrow(WalletNotFoundException::new);
    }

    /** W11: a customer's wallets as an administrator sees them, closed ones included. */
    @Transactional(readOnly = true)
    public List<Wallet> customerWalletsOf(UUID ownerId) {
        return wallets.findByOwnerId(ownerId).stream().sorted(OPEN_FIRST).toList();
    }

    /** W11: the customer wallet with this account number, closed or not; system wallets have none. */
    @Transactional(readOnly = true)
    public List<Wallet> customerWalletsByAccountNumber(String accountNumber) {
        return wallets.findByAccountNumber(accountNumber).stream().toList();
    }

    /** W11: any customer wallet, closed ones included; a system wallet answers as missing. */
    @Transactional(readOnly = true)
    public Wallet customerWallet(UUID walletId) {
        return wallets.findById(walletId).filter(Wallet::isCustomer).orElseThrow(WalletNotFoundException::new);
    }
}
