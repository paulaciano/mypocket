package com.amillioncodelines.mypocket.walletcore;

import com.amillioncodelines.mypocket.walletcore.cashout.application.PayoutProvider;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A payout provider that accepts every request and confirms every cancellation, except for the withdrawals told
 * otherwise.
 */
public class FakePayoutProvider implements PayoutProvider {

    private final Map<UUID, AtomicInteger> calls = new ConcurrentHashMap<>();
    private final Map<UUID, AtomicInteger> cancellations = new ConcurrentHashMap<>();
    private final Set<UUID> failing = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Cancellation.Answer> answers = new ConcurrentHashMap<>();

    @Override
    public void requestPayout(PayoutRequest request) {
        calls.computeIfAbsent(request.withdrawalId(), id -> new AtomicInteger()).incrementAndGet();
        if (failing.contains(request.withdrawalId())) {
            throw new IllegalStateException("Simulated provider failure for " + request.destination());
        }
    }

    @Override
    public Cancellation cancelPayout(UUID withdrawalId) {
        cancellations.computeIfAbsent(withdrawalId, id -> new AtomicInteger()).incrementAndGet();
        if (failing.contains(withdrawalId)) {
            throw new IllegalStateException("Simulated provider failure");
        }
        var answer = answers.getOrDefault(withdrawalId, Cancellation.Answer.CANCELLED);
        return new Cancellation(answer, "CANCEL-" + answer + "-" + withdrawalId);
    }

    public void fail(UUID withdrawalId) {
        failing.add(withdrawalId);
    }

    public void recover(UUID withdrawalId) {
        failing.remove(withdrawalId);
    }

    public void answerCancellation(UUID withdrawalId, Cancellation.Answer answer) {
        answers.put(withdrawalId, answer);
    }

    public int calls(UUID withdrawalId) {
        return count(calls, withdrawalId);
    }

    public int cancellations(UUID withdrawalId) {
        return count(cancellations, withdrawalId);
    }

    private static int count(Map<UUID, AtomicInteger> counts, UUID withdrawalId) {
        var count = counts.get(withdrawalId);
        return count == null ? 0 : count.get();
    }
}
