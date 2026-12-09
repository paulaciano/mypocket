package com.amillioncodelines.mypocket.frauddetector.rate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The transfers each wallet sent in the last minutes, by the time of the transfer (F1-F4). Kept in memory only, and
 * not thread-safe: one listener thread uses it.
 */
public class TransferRateWindows {

    public static final Duration WINDOW = Duration.ofSeconds(60);

    private record Transfer(UUID eventId, Instant at) {}

    private static final class Wallet {
        private final List<Transfer> transfers = new ArrayList<>();
        private Instant latest;
        private Instant lastAlert;
        private Instant touched;
    }

    private final int maxTransfers;
    private final Clock clock;
    private final Map<UUID, Wallet> wallets = new HashMap<>();
    private Instant lastSweep;

    public TransferRateWindows(int maxTransfers, Clock clock) {
        this.maxTransfers = maxTransfers;
        this.clock = clock;
        this.lastSweep = clock.instant();
    }

    /**
     * Counts the transfer once per event id (F3) and returns the burst it shows, if no alert was raised for the
     * wallet within a window of it (F2). A repeated event is not counted again, but still returns the burst while
     * its alert has not been raised, so an alert that could not be published is not lost.
     */
    public Optional<Burst> record(UUID walletId, UUID eventId, Instant at) {
        var now = clock.instant();
        sweep(now);
        var wallet = wallets.computeIfAbsent(walletId, id -> new Wallet());
        wallet.touched = now;
        // Events of one wallet arrive in order (E3): one this old is a repeat whose window was already evaluated.
        if (wallet.latest != null && !at.isAfter(wallet.latest.minus(WINDOW))) {
            return Optional.empty();
        }
        if (wallet.transfers.stream().noneMatch(t -> t.eventId().equals(eventId))) {
            wallet.transfers.add(new Transfer(eventId, at));
            wallet.transfers.sort(Comparator.comparing(Transfer::at));
        }
        if (wallet.latest == null || at.isAfter(wallet.latest)) {
            wallet.latest = at;
            // Any window that a later transfer can fall in starts after latest - WINDOW.
            var oldest = wallet.latest.minus(WINDOW.multipliedBy(2));
            wallet.transfers.removeIf(t -> !t.at().isAfter(oldest));
        }
        var transfers = busiestWindow(wallet.transfers, at);
        if (transfers <= maxTransfers || alertedWithinWindow(wallet, at)) {
            return Optional.empty();
        }
        return Optional.of(new Burst(walletId, transfers, at));
    }

    /** The alert for the burst was published. */
    public void alerted(Burst burst) {
        var wallet = wallets.get(burst.walletId());
        if (wallet != null && (wallet.lastAlert == null || burst.at().isAfter(wallet.lastAlert))) {
            wallet.lastAlert = burst.at();
        }
    }

    int wallets() {
        return wallets.size();
    }

    /** The most transfers in one window [start, start + WINDOW) that contains {@code at}. */
    private static int busiestWindow(List<Transfer> transfers, Instant at) {
        var most = 0;
        for (var start : transfers) {
            if (start.at().isAfter(at) || !start.at().isAfter(at.minus(WINDOW))) {
                continue;
            }
            var end = start.at().plus(WINDOW);
            var count = (int) transfers.stream()
                    .filter(t -> !t.at().isBefore(start.at()) && t.at().isBefore(end))
                    .count();
            most = Math.max(most, count);
        }
        return most;
    }

    private static boolean alertedWithinWindow(Wallet wallet, Instant at) {
        return wallet.lastAlert != null
                && Duration.between(wallet.lastAlert, at).abs().compareTo(WINDOW) < 0;
    }

    /**
     * F4: forgets the wallets that sent nothing for a window, so memory does not grow with every wallet ever seen.
     * Measured on this machine's clock: while a backlog is read, transfer times run faster than it.
     */
    private void sweep(Instant now) {
        if (Duration.between(lastSweep, now).compareTo(WINDOW) < 0) {
            return;
        }
        lastSweep = now;
        var idleSince = now.minus(WINDOW);
        wallets.values().removeIf(w -> w.touched.isBefore(idleSince));
    }
}
