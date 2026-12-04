package com.amillioncodelines.mypocket.walletcore.events.infrastructure;

import com.amillioncodelines.mypocket.walletcore.events.domain.ProcessedEvent;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ProcessedEventRepository extends Repository<ProcessedEvent, UUID> {

    /**
     * Returns 0 if the event was already processed. A concurrent delivery of the same event waits on the
     * primary key until the first one commits, so only one of them gets 1.
     */
    @Modifying
    @Query(
            value =
                    "insert into processed_events (event_id, processed_at) values (:eventId, :at) on conflict do nothing",
            nativeQuery = true)
    int markProcessed(UUID eventId, Instant at);
}
