package com.amillioncodelines.mypocket.walletcore;

import com.amillioncodelines.mypocket.walletcore.cashout.application.PayoutTimer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Keeps the scheduled payout steps until a test runs them, so tests decide when time passes. */
public class ManualPayoutTimer implements PayoutTimer {

    public record Step(UUID withdrawalId, Instant at, Runnable step) {}

    private final List<Step> steps = new ArrayList<>();

    @Override
    public synchronized void schedule(UUID withdrawalId, Instant at, Runnable step) {
        // Like the real timer: a withdrawal has at most one pending step.
        steps.removeIf(s -> s.withdrawalId().equals(withdrawalId));
        steps.add(new Step(withdrawalId, at, step));
    }

    /** The times of the steps scheduled for the withdrawal and not run yet. */
    public synchronized List<Instant> scheduled(UUID withdrawalId) {
        return steps.stream()
                .filter(s -> s.withdrawalId().equals(withdrawalId))
                .map(Step::at)
                .toList();
    }

    /** Runs the steps scheduled so far for the withdrawal, whatever their time; steps they schedule stay pending. */
    public void run(UUID withdrawalId) {
        List<Step> due;
        synchronized (this) {
            due = steps.stream()
                    .filter(s -> s.withdrawalId().equals(withdrawalId))
                    .toList();
            steps.removeAll(due);
        }
        due.forEach(s -> s.step().run());
    }

    public synchronized void forget(UUID withdrawalId) {
        steps.removeIf(s -> s.withdrawalId().equals(withdrawalId));
    }
}
