package com.amillioncodelines.mypocket.walletcore.cashout.infrastructure;

import com.amillioncodelines.mypocket.walletcore.cashout.domain.Withdrawal;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface WithdrawalRepository extends JpaRepository<Withdrawal, UUID> {

    /** CO8: a settlement waits for any other step on the same withdrawal, so only one outcome is applied. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Withdrawal w where w.id = :id")
    Optional<Withdrawal> lockById(UUID id);

    @Query("""
            select count(w) > 0 from Withdrawal w
            where w.walletId = :walletId
              and w.status = com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus.PENDING""")
    boolean existsPendingFor(UUID walletId);

    /** CO4: what the wallet has withdrawn since {@code from}; failed withdrawals returned the money. */
    @Query("""
            select coalesce(sum(w.amount), 0) from Withdrawal w
            where w.walletId = :walletId
              and w.createdAt >= :from
              and w.status <> com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus.FAILED""")
    BigDecimal withdrawnSince(UUID walletId, Instant from);

    /**
     * ADR-0011: locks the withdrawal if its next payout step is due. A row another instance holds is skipped, so two
     * instances never run the same step at the same time.
     */
    @Query(value = """
            select * from withdrawals
            where id = :id and status = 'PENDING' and next_attempt_at <= :now
            for update skip locked""", nativeQuery = true)
    Optional<Withdrawal> lockDueStep(UUID id, Instant now);

    /** ADR-0011: the payout steps still to run, to schedule them again when the application starts. */
    @Query("""
            select new com.amillioncodelines.mypocket.walletcore.cashout.infrastructure.PendingPayoutStep(
                w.id, w.nextAttemptAt)
            from Withdrawal w
            where w.status = com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus.PENDING
              and w.nextAttemptAt is not null""")
    List<PendingPayoutStep> pendingSteps();

    @Query("""
            select count(w) from Withdrawal w
            where w.status = com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus.PENDING""")
    long countPending();

    @Query("""
            select min(w.createdAt) from Withdrawal w
            where w.status = com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus.PENDING""")
    Optional<Instant> oldestPending();
}
