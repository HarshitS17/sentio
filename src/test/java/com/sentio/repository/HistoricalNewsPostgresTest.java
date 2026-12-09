package com.sentio.repository;

import com.sentio.market.HistoricalNewsArticle;
import com.sentio.market.HistoricalNewsIngestion;
import com.sentio.market.NseSecurityCatalog;
import com.sentio.market.PilotReadinessService;
import com.sentio.market.SecurityRelevance;
import com.sentio.market.FinancialEventClassifier;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.r2dbc.core.DatabaseClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.time.Instant;

import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class HistoricalNewsPostgresTest {
    @Test
    void storesRealFirstSeenTimeAndGroupsSyndicatedFixturesWithoutInflatingStoryCount() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
            postgres.start();
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").load().migrate();
            var factory = ConnectionFactories.get(ConnectionFactoryOptions.builder()
                    .option(DRIVER, "postgresql").option(HOST, postgres.getHost())
                    .option(PORT, postgres.getFirstMappedPort()).option(DATABASE, postgres.getDatabaseName())
                    .option(USER, postgres.getUsername()).option(PASSWORD, postgres.getPassword()).build());
            DatabaseClient database = DatabaseClient.create(factory);
            HistoricalNewsIngestion ingestion = new HistoricalNewsIngestion(new HistoricalNewsStore(database),
                    new SecurityRelevance());
            PilotReadinessService readiness = new PilotReadinessService(database, new NseSecurityCatalog(),
                    new com.sentio.market.NseExchangeCalendar());
            assertThat(readiness.report().collectList().block()).hasSize(7)
                    .allSatisfy(row -> assertThat(row.status()).isEqualTo("NO_DATA"));
            Instant publication = Instant.parse("2026-01-01T10:00:00Z");
            var first = candidate("https://fixture.test/first", "Publisher One", publication);
            assertThat(ingestion.ingestBackfill(first).block()).isTrue();
            // Simulate an application clock ahead of PostgreSQL after an article is stored.
            // Ingestion must conservatively record the later time, not violate news_entity_clock.
            Instant skewedClassification = Instant.now().plusSeconds(120);
            var skewed = new HistoricalNewsIngestion.Candidate("NSE_EQ|INE009A01021",
                    "Infosys reports earnings", "Publisher Clock", URI.create("https://fixture.test/clock-skew"),
                    publication, publication.plusSeconds(60), "fixture",
                    HistoricalNewsArticle.LicenseStatus.VERIFIED_FOR_RESEARCH);
            String skewedId = com.sentio.model.ArticleIdentity.create(skewed.securityKey(),
                    skewed.sourceUrl().toString(), skewed.headline(), publication);
            var stored = new HistoricalNewsArticle(skewedId, skewed.securityKey(), "clock-skew-story",
                    skewed.headline(), skewed.publisher(), skewed.sourceUrl(), publication,
                    publication.plusSeconds(60), skewedClassification, false, "fixture",
                    HistoricalNewsArticle.LicenseStatus.VERIFIED_FOR_RESEARCH,
                    HistoricalNewsArticle.MatchQuality.COMPANY_NAME, null, null);
            var store = new HistoricalNewsStore(database);
            assertThat(store.saveIfAbsent(stored).block()).isTrue();
            var resolutions = new SecurityRelevance().resolve(skewed.headline());
            var detections = new FinancialEventClassifier().classify(skewed.headline(), skewedId,
                    "clock-skew-story", resolutions, skewedClassification);
            store.saveIntelligence(skewedId, skewed.headline(), skewedClassification,
                    resolutions, detections).block();
            store.ensureResearchContent(stored).block();
            assertThat(database.sql("SELECT attested_at >= :first_seen AS valid FROM research_news_content_links " +
                            "WHERE article_id=:id")
                    .bind("first_seen", skewedClassification.atOffset(java.time.ZoneOffset.UTC))
                    .bind("id", skewedId).map((row, meta) -> row.get("valid", Boolean.class))
                    .one().block()).isTrue();
            for (String table : java.util.List.of("news_entity_revisions", "news_classification_runs",
                    "news_event_revisions")) {
                var clocks = database.sql("SELECT classified_at, ingested_at FROM " + table + " WHERE article_id=:id")
                        .bind("id", skewedId).map((row, meta) -> java.util.List.of(
                                row.get("classified_at", java.time.OffsetDateTime.class),
                                row.get("ingested_at", java.time.OffsetDateTime.class)))
                        .one().block();
                assertThat(clocks).hasSize(2);
                assertThat(clocks.get(1)).isAfterOrEqualTo(clocks.get(0));
            }
            assertThat(ingestion.ingestBackfill(first).block()).isFalse();
            String firstId = com.sentio.model.ArticleIdentity.create("NSE_EQ|INE002A01018",
                    "https://fixture.test/first", "Reliance Industries reports earnings", publication);
            assertThat(database.sql("SELECT count(*) AS n FROM news_classification_runs WHERE article_id=:id")
                    .bind("id", firstId).map((row, meta) -> row.get("n", Long.class)).one().block())
                    .isEqualTo(1L);
            assertThat(database.sql("SELECT count(*) AS n FROM news_event_revisions WHERE article_id=:id")
                    .bind("id", firstId).map((row, meta) -> row.get("n", Long.class)).one().block())
                    .isEqualTo(1L);
            assertThat(database.sql("SELECT count(*) AS n FROM research_news_content_links WHERE article_id=:id")
                    .bind("id", firstId).map((row, meta) -> row.get("n", Long.class)).one().block())
                    .isEqualTo(1L);
            database.sql("""
                    INSERT INTO news_classification_runs
                      (article_id,security_key,classifier_version,classified_at,event_count)
                    VALUES (:id,'NSE_EQ|INE002A01018','headline-rules-next',now(),0)
                    """).bind("id", firstId).fetch().rowsUpdated().block();
            assertThat(database.sql("SELECT count(*) AS n FROM news_classification_runs WHERE article_id=:id")
                    .bind("id", firstId).map((row, meta) -> row.get("n", Long.class)).one().block())
                    .isEqualTo(2L);
            assertThatThrownBy(() -> database.sql("UPDATE news_classification_runs SET event_count=9")
                    .fetch().rowsUpdated().block()).isInstanceOf(RuntimeException.class);
            assertThat(ingestion.ingestBackfill(candidate("https://fixture.test/syndicated", "Publisher Two",
                    publication)).block()).isTrue();
            var reliance = readiness.report().filter(row -> row.symbol().equals("RELIANCE")).single().block();
            assertThat(reliance.attributableArticles()).isEqualTo(2);
            assertThat(reliance.uniqueStories()).isEqualTo(1);
            assertThat(reliance.independentPublishers()).isEqualTo(2);
            assertThat(reliance.liveArticlesWithAvailability()).isZero();
            assertThat(reliance.barCount()).isZero();
            assertThat(reliance.missingSessions()).isNull();
            assertThat(reliance.status()).isEqualTo("NOT_READY");
            assertThatThrownBy(() -> ingestion.ingestBackfill(new HistoricalNewsIngestion.Candidate(
                    "NSE_EQ|INE002A01018", "Reliance rises", "Publisher", URI.create("https://fixture.test/bad"),
                    publication, publication, "fixture", HistoricalNewsArticle.LicenseStatus.VERIFIED_FOR_RESEARCH)).block())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static HistoricalNewsIngestion.Candidate candidate(String url, String publisher, Instant published) {
        return new HistoricalNewsIngestion.Candidate("NSE_EQ|INE002A01018",
                "Reliance Industries reports earnings", publisher, URI.create(url), published,
                published.plusSeconds(60), "fixture", HistoricalNewsArticle.LicenseStatus.VERIFIED_FOR_RESEARCH);
    }
}
