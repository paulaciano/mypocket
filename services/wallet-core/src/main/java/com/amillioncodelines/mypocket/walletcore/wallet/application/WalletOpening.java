package com.amillioncodelines.mypocket.walletcore.wallet.application;

import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.AccountNumber;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletOpening {

    private static final int MAX_ACCOUNT_NUMBER_ATTEMPTS = 5;

    private final WalletRepository wallets;
    private final Clock clock;
    private final RandomGenerator random = new SecureRandom();

    WalletOpening(WalletRepository wallets, Clock clock) {
        this.wallets = wallets;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<Wallet> openCustomerWallets(UUID ownerId) {
        var now = now();
        return Arrays.stream(Currency.values())
                .map(currency -> wallets.save(Wallet.open(newAccountNumber(), ownerId, currency, now)))
                .toList();
    }

    /** W12. Flushed, so a second open wallet in the currency fails here. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Wallet openReplacement(UUID ownerId, Currency currency) {
        return wallets.saveAndFlush(Wallet.open(newAccountNumber(), ownerId, currency, now()));
    }

    // PostgreSQL keeps microseconds: the wallet returned now must equal the one read back later.
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private String newAccountNumber() {
        for (int attempt = 0; attempt < MAX_ACCOUNT_NUMBER_ATTEMPTS; attempt++) {
            var candidate = AccountNumber.generate(random);
            if (!wallets.existsByAccountNumber(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not generate a free account number");
    }
}
