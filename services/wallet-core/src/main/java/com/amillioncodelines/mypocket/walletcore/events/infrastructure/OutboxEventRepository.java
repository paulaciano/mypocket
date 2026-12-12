package com.amillioncodelines.mypocket.walletcore.events.infrastructure;

import com.amillioncodelines.mypocket.walletcore.events.domain.OutboxEvent;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface OutboxEventRepository extends Repository<OutboxEvent, UUID> {

    OutboxEvent save(OutboxEvent event);

    /** Released at the end of the transaction. */
    @Query(value = "select pg_try_advisory_xact_lock(:key)", nativeQuery = true)
    boolean tryRelayLock(long key);

    @Query("select e from OutboxEvent e where e.publishedAt is null order by e.seq")
    List<OutboxEvent> findPending(Limit limit);

    @Query("select count(e) from OutboxEvent e where e.publishedAt is null")
    long countPending();

    @Query("select min(e.createdAt) from OutboxEvent e where e.publishedAt is null")
    Optional<Instant> oldestPending();
}
