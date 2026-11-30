package com.amillioncodelines.mypocket.walletcore;

import com.amillioncodelines.mypocket.walletcore.cashout.application.PayoutProvider;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** A payout provider that accepts every request, except for the withdrawals told to fail. */
public class FakePayoutProvider implements PayoutProvider {

    private final Map<UUID, AtomicInteger> calls = new ConcurrentHashMap<>();
    private final Set<UUID> failing = ConcurrentHashMap.newKeySet();

    @Override
    public void requestPayout(PayoutRequest request) {
        calls.computeIfAbsent(request.withdrawalId(), id -> new AtomicInteger()).incrementAndGet();
        if (failing.contains(request.withdrawalId())) {
            throw new IllegalStateException("Simulated provider failure for " + request.destination());
        }
    }

    public void fail(UUID withdrawalId) {
        failing.add(withdrawalId);
    }

    public void recover(UUID withdrawalId) {
        failing.remove(withdrawalId);
    }

    public int calls(UUID withdrawalId) {
        var count = calls.get(withdrawalId);
        return count == null ? 0 : count.get();
    }
}
