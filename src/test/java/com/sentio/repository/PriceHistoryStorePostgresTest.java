package com.sentio.repository;

import com.sentio.model.PriceHistoryItem;
import com.sentio.model.PriceTick;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.r2dbc.core.DatabaseClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;

import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class PriceHistoryStorePostgresTest {
    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    private static PriceHistoryStore store;

    @BeforeEach
    void clearPriceRows() throws Exception {
        try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("DELETE FROM price_ticks");
        }
    }

    @BeforeAll
    static void migrateFromExistingNewsSchema() throws Exception {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").target("1").load().migrate();
        try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO news_articles (article_id, ticker, title, ingested_at,
                      sentiment_score, sentiment_label, sentiment_scored_at, sentiment_model)
                    VALUES ('existing-news', 'AAPL', 'Existing', now(), 0.1, 'NEUTRAL', now(), 'test')
                    """);
        }
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").load().migrate();
        var factory = ConnectionFactories.get(ConnectionFactoryOptions.builder()
                .option(DRIVER, "postgresql").option(HOST, POSTGRES.getHost())
                .option(PORT, POSTGRES.getFirstMappedPort()).option(DATABASE, POSTGRES.getDatabaseName())
                .option(USER, POSTGRES.getUsername()).option(PASSWORD, POSTGRES.getPassword()).build());
        store = new PriceHistoryStore(DatabaseClient.create(factory));
    }

    @Test
    void migrationPreservesNewsAndCreatesPriceConstraintsAndIndex() throws Exception {
        try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.createStatement()) {
            try (var result = statement.executeQuery("SELECT count(*) FROM news_articles WHERE article_id = 'existing-news'")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1)).isEqualTo(1);
            }
            try (var result = statement.executeQuery("SELECT indexname FROM pg_indexes WHERE tablename = 'price_ticks'")) {
                java.util.Set<String> indexes = new java.util.HashSet<>();
                while (result.next()) indexes.add(result.getString(1));
                assertThat(indexes).contains("price_ticks_pkey", "idx_price_ticks_ticker_time");
            }
            assertThatThrownBy(() -> statement.execute("""
                    INSERT INTO price_ticks (event_id, ticker, price, price_change, change_percent,
                      volume, observed_at, ingested_at)
                    VALUES ('bad', 'AAPL', 0, 0, 0, 0, now(), now())
                    """)).isInstanceOf(java.sql.SQLException.class);
        }
    }

    @Test
    void duplicateReplayAndSameTimestampDistinctEvents() {
        Instant observed = Instant.parse("2026-11-01T10:00:00Z");
        PriceTick first = tick(100, observed);
        assertThat(store.save("AAPL", "payload-100", first).block()).isTrue();
        assertThat(store.save("AAPL", "payload-100", first).block()).isFalse();
        assertThat(store.save("AAPL", "payload-101", tick(101, observed)).block()).isTrue();
        List<PriceHistoryItem> rows = store.latest("AAPL", 10, null, null).collectList().block();
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.observedAt()).isEqualTo(observed);
            assertThat(row.ingestedAt()).isAfter(observed);
        });
        assertThat(rows).extracting(PriceHistoryItem::price).containsExactlyInAnyOrder(100.0, 101.0);
    }

    @Test
    void rangeAndLimitAreBounded() {
        store.save("AAPL", "older", tick(99, Instant.parse("2026-10-01T10:00:00Z"))).block();
        store.save("AAPL", "recent", tick(100, Instant.parse("2026-11-01T10:00:00Z"))).block();
        List<PriceHistoryItem> rows = store.latest("AAPL", 1,
                Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-11-01T23:59:59Z"))
                .collectList().block();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).observedAt()).isEqualTo(Instant.parse("2026-11-01T10:00:00Z"));
        assertThatThrownBy(() -> store.latest("AAPL", 501, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static PriceTick tick(double price, Instant observed) {
        return PriceTick.builder().ticker("AAPL").regularMarketPrice(price)
                .regularMarketChange(1).regularMarketChangePercent(1)
                .regularMarketVolume(1000).fetchedAt(observed).build();
    }
}
