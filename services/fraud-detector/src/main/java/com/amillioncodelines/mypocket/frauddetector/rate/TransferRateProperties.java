package com.amillioncodelines.mypocket.frauddetector.rate;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** F1: a wallet may send at most {@code maxTransfers} transfers within any 60-second window. */
@ConfigurationProperties("mypocket.fraud.transfer-rate")
public record TransferRateProperties(int maxTransfers) {

    public TransferRateProperties {
        if (maxTransfers < 1) {
            throw new IllegalArgumentException("mypocket.fraud.transfer-rate.max-transfers must be at least 1");
        }
    }
}
