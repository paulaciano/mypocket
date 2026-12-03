package com.amillioncodelines.mypocket.walletcore.wallet.infrastructure;

import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface WalletRepository extends JpaRepository<Wallet, UUID> {

    boolean existsByAccountNumber(String accountNumber);

    @Query("select w.id from Wallet w where w.accountNumber = :accountNumber")
    Optional<UUID> findIdByAccountNumber(String accountNumber);

    /** Locks the customer wallet with this account number, so its status and balance are current. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Wallet w where w.accountNumber = :accountNumber")
    Optional<Wallet> lockByAccountNumber(String accountNumber);

    List<Wallet> findByOwnerIdOrderByCurrency(UUID ownerId);

    List<Wallet> findByOwnerId(UUID ownerId);

    Optional<Wallet> findByAccountNumber(String accountNumber);

    Optional<Wallet> findByIdAndOwnerId(UUID id, UUID ownerId);

    /** W10: what a customer sees of their own wallets; closed ones are only for administrators (W11). */
    @Query("""
            select w from Wallet w
            where w.ownerId = :ownerId
              and w.status <> com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus.CLOSED
            order by w.currency""")
    List<Wallet> findOpenByOwnerId(UUID ownerId);

    @Query("""
            select w from Wallet w
            where w.id = :id
              and w.ownerId = :ownerId
              and w.status <> com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus.CLOSED""")
    Optional<Wallet> findOpenByIdAndOwnerId(UUID id, UUID ownerId);

    /** W1: whether the customer already has a wallet in this currency that is not closed. */
    @Query("""
            select count(w) > 0 from Wallet w
            where w.ownerId = :ownerId
              and w.currency = :currency
              and w.status <> com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus.CLOSED""")
    boolean existsOpen(UUID ownerId, Currency currency);

    Optional<Wallet> findByPurposeAndCurrency(SystemPurpose purpose, Currency currency);

    /**
     * Locks the given customer wallets in ascending id order, in one query, so concurrent operations on the
     * same wallets never deadlock (ADR-0004). System wallets are not locked: they have no cached balance.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select w from Wallet w
            where w.id in :ids
              and w.kind = com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletKind.CUSTOMER
            order by w.id""")
    List<Wallet> lockCustomerWallets(Collection<UUID> ids);
}
