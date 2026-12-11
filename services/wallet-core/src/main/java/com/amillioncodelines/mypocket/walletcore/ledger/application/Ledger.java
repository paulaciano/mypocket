package com.amillioncodelines.mypocket.walletcore.ledger.application;

import com.amillioncodelines.mypocket.walletcore.ledger.domain.EntryDirection;
import com.amillioncodelines.mypocket.walletcore.ledger.domain.LedgerEntry;
import com.amillioncodelines.mypocket.walletcore.ledger.domain.LedgerTransaction;
import com.amillioncodelines.mypocket.walletcore.ledger.domain.TransactionType;
import com.amillioncodelines.mypocket.walletcore.ledger.infrastructure.LedgerEntryRepository;
import com.amillioncodelines.mypocket.walletcore.ledger.infrastructure.LedgerTransactionRepository;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Money;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The only component that writes ledger entries and changes balances (ADR-0003). */
@Service
public class Ledger {

    private final WalletRepository wallets;
    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entries;
    private final EntityManager entityManager;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    Ledger(
            WalletRepository wallets,
            LedgerTransactionRepository transactions,
            LedgerEntryRepository entries,
            EntityManager entityManager,
            Clock clock,
            ApplicationEventPublisher events) {
        this.wallets = wallets;
        this.transactions = transactions;
        this.entries = entries;
        this.entityManager = entityManager;
        this.clock = clock;
        this.events = events;
    }

    /** L1, L4: status rules belong to the caller. */
    @Transactional(propagation = Propagation.MANDATORY)
    public LedgerTransaction move(
            TransactionType type, Money money, String externalReference, UUID fromWalletId, UUID toWalletId) {
        return move(type, money, externalReference, null, fromWalletId, toWalletId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public LedgerTransaction move(
            TransactionType type,
            Money money,
            String externalReference,
            String description,
            UUID fromWalletId,
            UUID toWalletId) {
        if (fromWalletId.equals(toWalletId)) {
            throw new IllegalArgumentException("Source and destination must be different wallets");
        }
        var involved = lockCustomerWallets(fromWalletId, toWalletId);
        var from = involved.computeIfAbsent(fromWalletId, this::existing);
        var to = involved.computeIfAbsent(toWalletId, this::existing);

        if (from.currency() != money.currency() || to.currency() != money.currency()) {
            throw new CurrencyMismatchException();
        }
        if (from.isCustomer()) {
            if (!from.covers(money.amount())) {
                throw new InsufficientFundsException();
            }
            from.debit(money.amount());
        }
        if (to.isCustomer()) {
            to.credit(money.amount());
        }

        // PostgreSQL keeps microseconds: the result returned now must equal the one read back later (CI2).
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var transaction =
                transactions.saveAndFlush(new LedgerTransaction(type, money, externalReference, description, now));
        entries.save(new LedgerEntry(transaction.id(), from.id(), EntryDirection.DEBIT, money.amount(), now));
        entries.save(new LedgerEntry(transaction.id(), to.id(), EntryDirection.CREDIT, money.amount(), now));
        events.publishEvent(new MoneyMoved(type, money));
        return transaction;
    }

    /** ADR-0004 order. System wallets are neither locked nor returned. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Wallet> lockCustomerWallets(UUID... walletIds) {
        var locked = new HashMap<UUID, Wallet>();
        for (var wallet : wallets.lockCustomerWallets(List.of(walletIds))) {
            // The lock query hands back a wallet the caller may have loaded earlier, with a stale balance.
            entityManager.refresh(wallet);
            locked.put(wallet.id(), wallet);
        }
        return locked;
    }

    @Transactional(readOnly = true)
    public Optional<Posted> findByReference(TransactionType type, String externalReference) {
        return transactions
                .findByTypeAndExternalReference(type, externalReference)
                .map(this::posted);
    }

    @Transactional(readOnly = true)
    public Optional<Posted> find(TransactionType type, UUID transactionId) {
        return transactions.findByIdAndType(transactionId, type).map(this::posted);
    }

    public record Posted(LedgerTransaction transaction, UUID debitedWalletId, UUID creditedWalletId) {}

    private Posted posted(LedgerTransaction transaction) {
        UUID debited = null;
        UUID credited = null;
        for (var entry : entries.findByTransactionId(transaction.id())) {
            if (entry.direction() == EntryDirection.DEBIT) {
                debited = entry.walletId();
            } else {
                credited = entry.walletId();
            }
        }
        return new Posted(transaction, debited, credited);
    }

    private Wallet existing(UUID walletId) {
        return wallets.findById(walletId).orElseThrow(() -> new IllegalArgumentException("Unknown wallet " + walletId));
    }
}
