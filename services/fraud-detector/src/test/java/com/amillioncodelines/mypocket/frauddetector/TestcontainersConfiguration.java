package com.amillioncodelines.mypocket.frauddetector;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.testcontainers.kafka.KafkaContainer;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    // Keep in sync with the Kafka image in compose.yaml.
    static final String KAFKA_IMAGE = "apache/kafka:4.4.0";

    @Bean
    @ServiceConnection
    KafkaContainer kafka() {
        return new KafkaContainer(KAFKA_IMAGE);
    }

    // wallet-core creates the topics; here they stand in for it.
    @Bean
    NewTopic transfersTopic() {
        return TopicBuilder.name("wallet.transfers").partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic fraudAlertsTopic() {
        return TopicBuilder.name("fraud.alerts").partitions(3).replicas(1).build();
    }
}
