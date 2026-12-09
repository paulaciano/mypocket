package com.amillioncodelines.mypocket.frauddetector.rate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The transfers each wallet sent in the last minutes, by the time of the transfer (F1-F4). Kept in memory only, and
 * not thread-safe: one listener thread uses it.
 */
public class TransferRateWindows {

    public static final Duration WINDOW = Duration.ofSeconds(60);
    private static final Duration KEPT = WINDOW.multipliedBy(2);

    private record Transfer(UUID eventId, Instant at) {}

    private static final class Wallet {
        /** Sorted by time. */
        private final List<Transfer> transfers = new ArrayList<>();

        private final Set<UUID> eventIds = new HashSet<>();
        private Instant latest;
        private Instant lastAlert;
        private Instant touched;
    }

    private final int maxTransfers;
    private final Clock clock;
    private final Map<UUID, Wallet> wallets = new HashMap<>();
    private Instant lastSweep;
    /** The latest transfer time read, of any wallet. */
    private Instant watermark;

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
        // Throws for a time too close to the limits of Instant before anything changes, so it cannot spoil the wallet.
        var oldest = at.minus(KEPT);
        at.plus(WINDOW);
        var now = clock.instant();
        sweep(now);
        var wallet = wallets.computeIfAbsent(walletId, id -> new Wallet());
        wallet.touched = now;
        // Events of one wallet arrive in order (E3): one this old is a repeat whose window was already evaluated.
        if (wallet.latest != null && !at.isAfter(wallet.latest.minus(WINDOW))) {
            return Optional.empty();
        }
        if (wallet.eventIds.add(eventId)) {
            wallet.transfers.add(firstAfter(wallet.transfers, at), new Transfer(eventId, at));
        }
        if (wallet.latest == null || at.isAfter(wallet.latest)) {
            wallet.latest = at;
            // Any window that a later transfer can fall in starts after latest - WINDOW.
            var gone = wallet.transfers.subList(0, firstAfter(wallet.transfers, oldest));
            gone.forEach(t -> wallet.eventIds.remove(t.eventId()));
            gone.clear();
        }
        if (watermark == null || at.isAfter(watermark)) {
            watermark = at;
        }
        if (alertedWithinWindow(wallet, at)) {
            return Optional.empty();
        }
        var transfers = busiestWindow(wallet.transfers, at);
        return transfers > maxTransfers ? Optional.of(new Burst(walletId, transfers, at)) : Optional.empty();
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

    /** The most transfers in one window [start, start + WINDOW) that contains {@code at}, in one pass. */
    private static int busiestWindow(List<Transfer> transfers, Instant at) {
        var most = 0;
        var end = 0;
        for (var start = firstAfter(transfers, at.minus(WINDOW)); start < transfers.size(); start++) {
            var startAt = transfers.get(start).at();
            if (startAt.isAfter(at)) {
                break;
            }
            var endAt = startAt.plus(WINDOW);
            end = Math.max(end, start);
            while (end < transfers.size() && transfers.get(end).at().isBefore(endAt)) {
                end++;
            }
            most = Math.max(most, end - start);
        }
        return most;
    }

    /** Index of the first transfer later than {@code at}. */
    private static int firstAfter(List<Transfer> transfers, Instant at) {
        int low = 0;
        int high = transfers.size();
        while (low < high) {
            var middle = (low + high) >>> 1;
            if (transfers.get(middle).at().isAfter(at)) {
                high = middle;
            } else {
                low = middle + 1;
            }
        }
        return low;
    }

    private static boolean alertedWithinWindow(Wallet wallet, Instant at) {
        return wallet.lastAlert != null
                && Duration.between(wallet.lastAlert, at).abs().compareTo(WINDOW) < 0;
    }

    /**
     * F4: forgets a wallet once nothing of it was read for a window and its latest transfer is more than two windows
     * older than the latest transfer read. While no events arrive, as during an outage, nothing is forgotten; while
     * a backlog is read, the wallets being read are kept.
     */
    private void sweep(Instant now) {
        if (watermark == null || Duration.between(lastSweep, now).compareTo(WINDOW) < 0) {
            return;
        }
        lastSweep = now;
        var idleSince = now.minus(WINDOW);
        var oldSince = watermark.minus(KEPT);
        wallets.values().removeIf(w -> w.touched.isBefore(idleSince) && w.latest.isBefore(oldSince));
    }
}
