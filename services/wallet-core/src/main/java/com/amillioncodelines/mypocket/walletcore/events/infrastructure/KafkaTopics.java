package com.amillioncodelines.mypocket.walletcore.events.infrastructure;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration(proxyBeanMethods = false)
public class KafkaTopics {

    public static final String TRANSFERS = "wallet.transfers";
    public static final String FRAUD_ALERTS = "fraud.alerts";
    private static final int PARTITIONS = 3;

    @Bean
    NewTopic transfersTopic() {
        return TopicBuilder.name(TRANSFERS).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic fraudAlertsTopic() {
        return TopicBuilder.name(FRAUD_ALERTS)
                .partitions(PARTITIONS)
                .replicas(1)
                .build();
    }
}
