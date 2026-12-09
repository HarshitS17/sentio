package com.sentio.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.market.NseExchangeCalendar;
import com.sentio.market.NseSecurityCatalog;
import io.r2dbc.spi.ConnectionFactories;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.r2dbc.core.DatabaseClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.DriverManager;
import java.util.LinkedHashMap;
import java.util.Map;

import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class ResearchRevisionStorePostgresTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KEY = "NSE_EQ|INE002A01018";

    @Test
    void v5PreservesLegacyRowsAndAppendsImmutableIdempotentRevisions() throws Exception {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
            postgres.start();
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").target("4").load().migrate();
            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var statement = connection.createStatement()) {
                statement.execute("""
                        INSERT INTO adjusted_daily_bars(security_key,session_date,provider,open_price,
                        high_price,low_price,close_price,volume,adjustment_status,
                        available_at,first_ingested_at,last_ingested_at,quality)
                        VALUES('NSE_EQ|INE002A01018','2026-01-19','legacy',100,100,100,100,1,
                        'UNAVAILABLE','2026-01-19T12:00:00Z','2026-01-19T12:01:00Z',
                        '2026-01-19T12:01:00Z','PROVISIONAL')
                        """);
                statement.execute("""
                        INSERT INTO historical_news(article_id,security_key,story_id,headline,publisher,
                        source_url,published_at,first_ingested_at,observed_live,provider,license_status,match_quality)
                        VALUES('legacy-article','NSE_EQ|INE002A01018','legacy-story','Old','Publisher',
                        'https://fixture.invalid/old','2026-01-19T06:00:00Z','2026-01-19T06:01:00Z',
                        false,'legacy','VERIFIED_FOR_RESEARCH','COMPANY_NAME')
                        """);
            }
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").load().migrate();
            var factory = ConnectionFactories.get(io.r2dbc.spi.ConnectionFactoryOptions.builder()
                    .option(DRIVER, "postgresql").option(HOST, postgres.getHost())
                    .option(PORT, postgres.getFirstMappedPort()).option(DATABASE, postgres.getDatabaseName())
                    .option(USER, postgres.getUsername()).option(PASSWORD, postgres.getPassword()).build());
            DatabaseClient database = DatabaseClient.create(factory);
            ResearchRevisionStore store = new ResearchRevisionStore(database,
                    new NseExchangeCalendar(), new NseSecurityCatalog());
            String first = bar("bar-v1", "100.00", "2026-01-20T12:00:00Z", null);
            String revised = bar("bar-v2", "98.00", "2026-01-21T12:00:00Z", "bar-v1");
            assertThat(store.appendBar(first).block()).isTrue();
            assertThat(store.appendBar(first).block()).isFalse();
            assertThat(store.appendBar(revised).block()).isTrue();
            assertThatThrownBy(() -> store.appendBar(bar("wrong-source", "97.00",
                    "2026-01-22T12:00:00Z", "bar-v2")
                    .replace("\"provider\":\"fixture\"", "\"provider\":\"other\"")).block())
                    .hasMessageContaining("Invalid superseded bar revision");
            assertThatThrownBy(() -> store.appendBar(bar("bar-v1", "90.00",
                    "2026-01-20T12:00:00Z", null)).block()).hasMessageContaining("Conflicting bar revision");
            assertThatThrownBy(() -> store.appendBar(bar("closed", "100.00",
                    "2026-01-20T12:00:00Z", null).replace("2026-01-20", "2026-01-26")).block())
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(store.appendNewsContent(content()).block()).isTrue();
            assertThat(store.appendNewsContent(content()).block()).isFalse();
            assertThat(store.appendSentiment(sentiment("sent-v1", .2f,
                    "2026-01-20T06:10:00Z", null)).block()).isTrue();
            assertThat(store.appendSentiment(sentiment("sent-v2", -.5f,
                    "2026-01-21T06:10:00Z", "sent-v1")).block()).isTrue();
            assertThat(store.appendSentiment(sentiment("sent-v1", .2f,
                    "2026-01-20T06:10:00Z", null)).block()).isFalse();
            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var statement = connection.createStatement()) {
                try (var rows = statement.executeQuery("""
                        SELECT (SELECT count(*) FROM adjusted_daily_bars WHERE provider='legacy'),
                        (SELECT count(*) FROM historical_news WHERE article_id='legacy-article'),
                        (SELECT count(*) FROM research_bar_revisions),
                        (SELECT count(*) FROM research_news_content_revisions),
                        (SELECT count(*) FROM research_sentiment_revisions)
                        """)) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getInt(1)).isEqualTo(1);
                    assertThat(rows.getInt(2)).isEqualTo(1);
                    assertThat(rows.getInt(3)).isEqualTo(2);
                    assertThat(rows.getInt(4)).isEqualTo(1);
                    assertThat(rows.getInt(5)).isEqualTo(2);
                }
                assertThatThrownBy(() -> statement.executeUpdate(
                        "UPDATE research_bar_revisions SET adjusted_close=77 WHERE revision_id='bar-v1'"))
                        .hasMessageContaining("append-only");
                assertThatThrownBy(() -> statement.executeUpdate(
                        "UPDATE research_news_content_revisions SET headline='changed' WHERE content_revision_id='content-v1'"))
                        .hasMessageContaining("append-only");
                assertThatThrownBy(() -> statement.executeUpdate(
                        "UPDATE research_sentiment_revisions SET sentiment_score=0 WHERE sentiment_revision_id='sent-v1'"))
                        .hasMessageContaining("append-only");
            }
        }
    }

    private static String bar(String id, String adjusted, String version, String supersedes) throws Exception {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("revision_id", id); row.put("security_key", KEY); row.put("session_date", "2026-01-20");
        row.put("provider", "fixture"); row.put("source_url", "https://fixture.invalid/bar");
        row.put("license_status", "SELF_CREATED_SYNTHETIC"); row.put("raw_close", "100.00");
        row.put("adjusted_close", adjusted); row.put("adjustment_method", "synthetic fixture");
        row.put("adjustment_factor", "1.0"); row.put("corporate_action_ref", "fixture-action");
        row.put("corporate_action_ambiguous", false); row.put("adjustment_status", "VERIFIED");
        row.put("quality", "VERIFIED"); row.put("source_available_at", "2026-01-20T11:30:00Z");
        row.put("first_ingested_at", "2026-01-20T11:31:00Z");
        row.put("adjustment_version_at", version); row.put("adjustment_ingested_at", version);
        row.put("supersedes_revision_id", supersedes);
        return JSON.writeValueAsString(row);
    }

    private static String content() throws Exception {
        return JSON.writeValueAsString(Map.ofEntries(
                Map.entry("content_revision_id", "content-v1"), Map.entry("article_id", "article-1"),
                Map.entry("security_key", KEY), Map.entry("story_id", "story-1"),
                Map.entry("headline", "Synthetic Reliance headline"), Map.entry("publisher", "Fixture publisher"),
                Map.entry("provider", "fixture"), Map.entry("source_url", "https://fixture.invalid/story"),
                Map.entry("source_content_hash", "a".repeat(64)),
                Map.entry("published_at", "2026-01-20T06:00:00Z"),
                Map.entry("provider_available_at", "2026-01-20T06:01:00Z"),
                Map.entry("first_ingested_at", "2026-01-20T06:02:00Z"),
                Map.entry("content_available_at", "2026-01-20T06:01:00Z"),
                Map.entry("content_ingested_at", "2026-01-20T06:02:00Z"),
                Map.entry("license_status", "SELF_CREATED_SYNTHETIC"),
                Map.entry("match_quality", "COMPANY_NAME")));
    }

    private static String sentiment(String id, float score, String time, String supersedes) throws Exception {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("sentiment_revision_id", id); row.put("content_revision_id", "content-v1");
        row.put("sentiment_score", score); row.put("sentiment_model", "fixture-model");
        row.put("sentiment_model_version", "v1");
        row.put("model_trained_through", "2026-01-01T00:00:00Z");
        row.put("computed_at", time); row.put("available_at", time); row.put("ingested_at", time);
        row.put("supersedes_sentiment_revision_id", supersedes);
        return JSON.writeValueAsString(row);
    }
}
