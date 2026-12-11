package com.sentio.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sentio.config.KafkaProducerService;
import com.sentio.model.PriceTick;
import com.sentio.processor.PriceHistoryConsumer;
import com.sentio.repository.PriceHistoryStore;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;
import org.springframework.r2dbc.core.DatabaseClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class PriceHistoryKafkaPostgresTest {
    @Test
    void consumesPersistsReplaysAfterRestartAndRoutesPoisonMessage() throws Exception {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
            postgres.start();
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").load().migrate();
            var factory = ConnectionFactories.get(ConnectionFactoryOptions.builder()
                    .option(DRIVER, "postgresql").option(HOST, postgres.getHost())
                    .option(PORT, postgres.getFirstMappedPort()).option(DATABASE, postgres.getDatabaseName())
                    .option(USER, postgres.getUsername()).option(PASSWORD, postgres.getPassword()).build());
            PriceHistoryStore store = new PriceHistoryStore(DatabaseClient.create(factory));
            EmbeddedKafkaKraftBroker broker = new EmbeddedKafkaKraftBroker(1, 1);
            broker.brokerListProperty("sentio.price.integration.bootstrap");
            broker.kafkaPorts(0);
            broker.afterPropertiesSet();
            DefaultKafkaProducerFactory<String, String> producerFactory = null;
            PriceHistoryConsumer consumer = null;
            try {
                broker.addTopics("price-tick", "price-tick-dlq");
                Map<String, Object> producerProperties = new HashMap<>();
                producerProperties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString());
                producerProperties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
                producerProperties.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
                producerFactory = new DefaultKafkaProducerFactory<>(producerProperties);
                KafkaTemplate<String, String> template = new KafkaTemplate<>(producerFactory);
                ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
                KafkaProducerService producer = new KafkaProducerService(template, mapper);
                KafkaProperties properties = new KafkaProperties();
                properties.setBootstrapServers(List.of(broker.getBrokersAsString()));
                properties.getConsumer().setKeyDeserializer(StringDeserializer.class);
                properties.getConsumer().setValueDeserializer(StringDeserializer.class);
                properties.getConsumer().setAutoOffsetReset("earliest");

                consumer = new PriceHistoryConsumer(mapper, store, producer, properties);
                consumer.start();
                Instant observed = Instant.parse("2026-11-01T10:00:00Z");
                PriceTick tick = PriceTick.builder().ticker("AAPL").regularMarketPrice(100)
                        .regularMarketChange(1).regularMarketChangePercent(1).regularMarketVolume(1000)
                        .fetchedAt(observed).build();
                String payload = mapper.writeValueAsString(tick);
                template.send("price-tick", "AAPL", payload).get();
                awaitCount(store, 1);
                template.send("price-tick", "AAPL", payload).get();
                awaitCount(store, 1);
                consumer.stop();
                consumer = new PriceHistoryConsumer(mapper, store, producer, properties);
                consumer.start();
                template.send("price-tick", "AAPL", payload).get();
                awaitCount(store, 1);
                assertThat(store.latest("AAPL", 10, null, null).collectList().block())
                        .singleElement().satisfies(row -> assertThat(row.observedAt()).isEqualTo(observed));

                Map<String, Object> readerProperties = new HashMap<>();
                readerProperties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString());
                readerProperties.put(ConsumerConfig.GROUP_ID_CONFIG, "price-dlq-reader-" + UUID.randomUUID());
                readerProperties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
                readerProperties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
                readerProperties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
                try (KafkaConsumer<String, String> dlq = new KafkaConsumer<>(readerProperties)) {
                    dlq.subscribe(List.of("price-tick-dlq"));
                    template.send("price-tick", "AAPL", "malformed-price").get();
                    boolean found = false;
                    long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
                    while (!found && System.nanoTime() < deadline) {
                        for (var record : dlq.poll(Duration.ofMillis(250)).records("price-tick-dlq")) {
                            if ("malformed-price".equals(record.value())) found = true;
                        }
                    }
                    assertThat(found).isTrue();
                    assertThat(store.latest("AAPL", 10, null, null).count().block()).isEqualTo(1);

                    // Reject new application connections in the actual PostgreSQL
                    // instance while Kafka remains available. Docker Desktop does not
                    // restore Testcontainers' forwarded host port on container restart.
                    setLogin(postgres, false);
                    String recoveryPayload = mapper.writeValueAsString(PriceTick.builder()
                            .ticker("AAPL").regularMarketPrice(101).regularMarketChange(2)
                            .regularMarketChangePercent(2).regularMarketVolume(1001)
                            .fetchedAt(observed.plusSeconds(60)).build());
                    template.send("price-tick", "AAPL", recoveryPayload).get();
                    org.apache.kafka.clients.consumer.ConsumerRecord<String, String> outageDeadLetter = null;
                    deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
                    while (outageDeadLetter == null && System.nanoTime() < deadline) {
                        for (var record : dlq.poll(Duration.ofMillis(250)).records("price-tick-dlq")) {
                            if (recoveryPayload.equals(record.value())) outageDeadLetter = record;
                        }
                    }
                    assertThat(outageDeadLetter).isNotNull();
                    // A terminal failure enters the DLQ once; nothing automatically
                    // sends it back into price-tick while the database stays denied.
                    assertThat(dlq.poll(Duration.ofSeconds(1)).records("price-tick-dlq")).isEmpty();
                    setLogin(postgres, true);
                    awaitDatabase(store);
                    assertThat(store.latest("AAPL", 10, null, null).count().block()).isEqualTo(1);
                    // An operator explicitly replays the DLQ payload. Event IDs make
                    // repeated replay harmless; the DLQ is never auto-consumed.
                    template.send("price-tick", outageDeadLetter.key(), outageDeadLetter.value()).get();
                    awaitCount(store, 2);
                    template.send("price-tick", outageDeadLetter.key(), outageDeadLetter.value()).get();
                    awaitCount(store, 2);
                }
            } finally {
                if (consumer != null) consumer.stop();
                if (producerFactory != null) producerFactory.destroy();
                broker.destroy();
            }
        }
    }

    private static void awaitCount(PriceHistoryStore store, long expected) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            if (store.latest("AAPL", 10, null, null).count().block() == expected) return;
            Thread.sleep(100);
        }
        assertThat(store.latest("AAPL", 10, null, null).count().block()).isEqualTo(expected);
    }

    private static void awaitDatabase(PriceHistoryStore store) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        RuntimeException lastFailure = null;
        while (System.nanoTime() < deadline) {
            try {
                store.latest("AAPL", 1, null, null).collectList().block(Duration.ofSeconds(2));
                return;
            } catch (RuntimeException unavailable) {
                lastFailure = unavailable;
                Thread.sleep(200);
            }
        }
        throw new AssertionError("PostgreSQL did not recover within 30 seconds", lastFailure);
    }

    private static void setLogin(PostgreSQLContainer<?> postgres, boolean enabled) throws Exception {
        if (!enabled) {
            var admin = postgres.execInContainer("psql", "-U", postgres.getUsername(), "-d",
                    postgres.getDatabaseName(), "-c", "CREATE ROLE sentio_outage_admin LOGIN SUPERUSER");
            assertThat(admin.getExitCode()).as(admin.getStderr()).isZero();
        }
        String command = "ALTER ROLE \"" + postgres.getUsername() + "\" " + (enabled ? "LOGIN" : "NOLOGIN");
        var result = postgres.execInContainer("psql", "-U", "sentio_outage_admin", "-d",
                postgres.getDatabaseName(), "-c", command);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }
}
