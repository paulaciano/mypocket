package com.amillioncodelines.mypocket.walletcore.idempotency.api;

import com.amillioncodelines.mypocket.walletcore.idempotency.application.Idempotency;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

public final class IdempotentResponses {

    public static final String KEY_HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";
    public static final String KEY_MESSAGE = "must have 1 to 100 visible ASCII characters";

    private IdempotentResponses() {}

    public static ResponseEntity<String> of(Idempotency.Response response) {
        var builder = ResponseEntity.status(response.status()).contentType(MediaType.APPLICATION_JSON);
        if (response.replayed()) {
            builder.header(REPLAYED_HEADER, "true");
        }
        // The stored JSON is sent as is, so a replay is byte-for-byte the original response (I3).
        return builder.body(response.body());
    }
}
