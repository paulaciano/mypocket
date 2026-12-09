package com.amillioncodelines.mypocket.frauddetector.events;

/** Created by wallet-core, which owns both topics (ADR-0002). */
final class KafkaTopics {

    static final String TRANSFERS = "wallet.transfers";
    static final String FRAUD_ALERTS = "fraud.alerts";

    private KafkaTopics() {}
}
