package com.amillioncodelines.mypocket.walletcore.events.infrastructure;

import com.amillioncodelines.mypocket.walletcore.events.domain.OutboxEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface OutboxEventRepository extends Repository<OutboxEvent, UUID> {

    OutboxEvent save(OutboxEvent event);

    /** Released at the end of the transaction. */
    @Query(value = "select pg_try_advisory_xact_lock(:key)", nativeQuery = true)
    boolean tryRelayLock(long key);

    @Query("select e from OutboxEvent e where e.publishedAt is null order by e.createdAt, e.id")
    List<OutboxEvent> findPending(Limit limit);
}
