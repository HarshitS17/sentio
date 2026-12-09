package com.sentio.repository;

import com.sentio.market.AdjustedDailyBar;
import com.sentio.market.MarketDataProvenance;
import com.sentio.market.NseExchangeCalendar;
import com.sentio.market.NseSecurityCatalog;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.r2dbc.core.DatabaseClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.LocalDate;

import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class AdjustedDailyBarStorePostgresTest {
    @Test
    void migratesWithoutTouchingNewsOrTicksAndUpsertsWithoutDowngradingAdjustment() throws Exception {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
            postgres.start();
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").target("2").load().migrate();
            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var statement = connection.createStatement()) {
                statement.execute("""
                        INSERT INTO news_articles(article_id,ticker,title,ingested_at,sentiment_score,
                            sentiment_label,sentiment_scored_at,sentiment_model)
                        VALUES('retained-news','AAPL','Existing',now(),0,'NEUTRAL',now(),'test')
                        """);
                statement.execute("""
                        INSERT INTO price_ticks(event_id,ticker,price,price_change,change_percent,volume,
                            observed_at,ingested_at) VALUES('retained-tick','AAPL',100,0,0,1,now(),now())
                        """);
            }
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").load().migrate();
            var factory = ConnectionFactories.get(ConnectionFactoryOptions.builder()
                    .option(DRIVER, "postgresql").option(HOST, postgres.getHost())
                    .option(PORT, postgres.getFirstMappedPort()).option(DATABASE, postgres.getDatabaseName())
                    .option(USER, postgres.getUsername()).option(PASSWORD, postgres.getPassword()).build());
            AdjustedDailyBarStore store = new AdjustedDailyBarStore(DatabaseClient.create(factory),
                    new NseExchangeCalendar(), new NseSecurityCatalog());
            AdjustedDailyBar provisional = bar(null, AdjustedDailyBar.AdjustmentStatus.UNRESOLVED_CORPORATE_ACTIONS,
                    Instant.parse("2026-11-03T10:00:00Z"));
            assertThat(store.upsert(provisional).block()).isTrue();
            assertThat(store.upsert(provisional).block()).isTrue();
            assertThat(store.history(provisional.canonicalSecurityKey(), LocalDate.parse("2026-11-01"),
                    LocalDate.parse("2026-11-04"), 10).collectList().block()).hasSize(1)
                    .first().satisfies(row -> assertThat(row.adjustedClose()).isNull());
            AdjustedDailyBar verified = bar(new BigDecimal("99.50"), AdjustedDailyBar.AdjustmentStatus.VERIFIED,
                    Instant.parse("2026-11-04T10:00:00Z"));
            assertThat(store.upsert(verified).block()).isTrue();
            assertThat(store.upsert(provisional).block()).isFalse();
            assertThat(store.history(verified.canonicalSecurityKey(), LocalDate.parse("2026-11-01"),
                    LocalDate.parse("2026-11-04"), 1).collectList().block())
                    .singleElement().satisfies(row -> assertThat(row.adjustedClose())
                            .isEqualByComparingTo("99.50"));
            Instant specialAvailable = Instant.parse("2026-11-08T12:30:00Z");
            AdjustedDailyBar special = new AdjustedDailyBar(verified.canonicalSecurityKey(),
                    LocalDate.parse("2026-11-08"), verified.open(), verified.high(), verified.low(),
                    verified.close(), verified.adjustedClose(), verified.volume(), verified.adjustmentMethod(),
                    verified.adjustmentStatus(), new MarketDataProvenance("fixture", "fixture://special",
                    specialAvailable, specialAvailable, specialAvailable.plusSeconds(1),
                    MarketDataProvenance.Quality.PROVISIONAL));
            assertThat(store.upsert(special).block()).isTrue();
            assertThat(store.history(special.canonicalSecurityKey(), LocalDate.parse("2026-11-01"),
                    LocalDate.parse("2026-11-09"), 10).collectList().block()).hasSize(2);
            assertThatThrownBy(() -> store.history(verified.canonicalSecurityKey(), LocalDate.parse("2026-11-01"),
                    LocalDate.parse("2026-11-04"), 1001)).isInstanceOf(IllegalArgumentException.class);
            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var statement = connection.createStatement()) {
                try (var rows = statement.executeQuery("SELECT (SELECT count(*) FROM news_articles WHERE article_id='retained-news'), (SELECT count(*) FROM price_ticks WHERE event_id='retained-tick')")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getInt(1)).isEqualTo(1);
                    assertThat(rows.getInt(2)).isEqualTo(1);
                }
            }
        }
    }

    private static AdjustedDailyBar bar(BigDecimal adjusted, AdjustedDailyBar.AdjustmentStatus status,
                                        Instant available) {
        return new AdjustedDailyBar("NSE_EQ|INE002A01018", LocalDate.parse("2026-11-02"),
                new BigDecimal("100"), new BigDecimal("101"), new BigDecimal("99"),
                new BigDecimal("100"), adjusted, 1000, adjusted == null ? null : "provider-supplied",
                status, new MarketDataProvenance("fixture", "fixture://bar", available, available,
                available.plusSeconds(1), MarketDataProvenance.Quality.PROVISIONAL));
    }
}
