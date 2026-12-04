package com.amillioncodelines.mypocket.walletcore;

import com.amillioncodelines.mypocket.walletcore.events.infrastructure.KafkaEventPublisher;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    // Keep in sync with the PostgreSQL image in compose.yaml.
    public static final String POSTGRES_IMAGE = "postgres:18.7-alpine";

    // Keep in sync with the Kafka image in compose.yaml.
    static final String KAFKA_IMAGE = "apache/kafka:4.4.0";

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(POSTGRES_IMAGE);
    }

    @Bean
    @ServiceConnection
    KafkaContainer kafka() {
        return new KafkaContainer(KAFKA_IMAGE);
    }

    @Bean
    @Primary
    SwitchableEventPublisher switchableEventPublisher(KafkaEventPublisher kafka) {
        return new SwitchableEventPublisher(kafka);
    }

    @Bean
    @Primary
    FakePayoutProvider fakePayoutProvider() {
        return new FakePayoutProvider();
    }

    @Bean
    @Primary
    ManualPayoutTimer manualPayoutTimer() {
        return new ManualPayoutTimer();
    }
}
