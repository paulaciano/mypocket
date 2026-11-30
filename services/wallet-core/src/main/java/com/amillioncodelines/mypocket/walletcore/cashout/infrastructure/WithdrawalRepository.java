package com.amillioncodelines.mypocket.walletcore.cashout.infrastructure;

import com.amillioncodelines.mypocket.walletcore.cashout.domain.Withdrawal;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface WithdrawalRepository extends JpaRepository<Withdrawal, UUID> {

    /** CO4: what the wallet has withdrawn since {@code from}; failed withdrawals returned the money. */
    @Query("""
            select coalesce(sum(w.amount), 0) from Withdrawal w
            where w.walletId = :walletId
              and w.createdAt >= :from
              and w.status <> com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus.FAILED""")
    BigDecimal withdrawnSince(UUID walletId, Instant from);

    /**
     * ADR-0011: locks the withdrawal if its payout request is due. A row another instance holds is skipped, so two
     * instances never send the same request at the same time.
     */
    @Query(value = """
            select * from withdrawals
            where id = :id and status = 'PENDING' and payout_state = 'TO_REQUEST' and next_attempt_at <= :now
            for update skip locked""", nativeQuery = true)
    Optional<Withdrawal> lockDuePayoutRequest(UUID id, Instant now);

    /** ADR-0011: the payout requests still to be sent, to schedule them again when the application starts. */
    @Query("""
            select new com.amillioncodelines.mypocket.walletcore.cashout.infrastructure.PendingPayoutStep(
                w.id, w.nextAttemptAt)
            from Withdrawal w
            where w.status = com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus.PENDING
              and w.payoutState = com.amillioncodelines.mypocket.walletcore.cashout.domain.PayoutState.TO_REQUEST""")
    List<PendingPayoutStep> pendingPayoutRequests();
}
