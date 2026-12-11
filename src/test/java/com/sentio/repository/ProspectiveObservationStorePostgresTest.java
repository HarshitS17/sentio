package com.sentio.repository;

import com.sentio.market.ProspectiveObservation;
import com.sentio.market.ProspectiveSourcePermissions;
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
import java.util.Map;
import java.util.Set;

import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class ProspectiveObservationStorePostgresTest {
    private static final String KEY = "NSE_EQ|INE002A01018";

    @Test
    void migrationPreservesHistoryAndCaptureIsAppendOnlyAndReplaySafe() throws Exception {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
            postgres.start();
            var config = Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword()).locations("classpath:db/migration");
            config.target("7").load().migrate();
            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword()); var statement = connection.createStatement()) {
                statement.execute("INSERT INTO historical_news(article_id,security_key,story_id,headline,publisher," +
                        "source_url,first_ingested_at,observed_live,provider,license_status,match_quality) " +
                        "VALUES('legacy', '" + KEY + "','story','Legacy','Fixture','https://fixture.test/legacy'," +
                        "now(),false,'fixture','VERIFIED_FOR_RESEARCH','COMPANY_NAME')");
            }
            config.target("8").load().migrate();
            var factory = ConnectionFactories.get(ConnectionFactoryOptions.builder()
                    .option(DRIVER, "postgresql").option(HOST, postgres.getHost())
                    .option(PORT, postgres.getFirstMappedPort()).option(DATABASE, postgres.getDatabaseName())
                    .option(USER, postgres.getUsername()).option(PASSWORD, postgres.getPassword()).build());
            DatabaseClient database = DatabaseClient.create(factory);
            var grant = new ProspectiveSourcePermissions.Grant("fixture-rights-v1",
                    "https://fixture.test/provenance", Set.of(ProspectiveObservation.Type.values()),
                    Map.of(KEY, "RELIANCE"));
            var store = new ProspectiveObservationStore(database,
                    new ProspectiveSourcePermissions(Map.of("fixture", grant)));
            var first = price("a".repeat(64), null, Instant.parse("2020-01-01T10:00:00Z"));
            assertThat(store.save(first).block()).isTrue();
            assertThat(store.save(first).block()).isFalse();
            assertThat(store.count().block()).isEqualTo(1L);
            assertThat(database.sql("SELECT first_seen_at=ingested_at AS same_clock, " +
                            "source_event_at<=ingested_at AS causal FROM prospective_observations")
                    .map((row, meta) -> row.get("same_clock", Boolean.class)
                            && row.get("causal", Boolean.class)).one().block()).isTrue();
            String id = database.sql("SELECT observation_id FROM prospective_observations")
                    .map((row, meta) -> row.get("observation_id", String.class)).one().block();
            var corrected = price("b".repeat(64), id, first.sourceEventAt());
            assertThat(store.save(corrected).block()).isTrue();
            assertThat(store.save(new ProspectiveObservation(ProspectiveObservation.Type.NEWS, KEY,
                    "RELIANCE", "fixture", "news-1", "https://fixture.test/news", null,
                    null, null, null, null, "Synthetic Reliance earnings headline", "Fixture",
                    null, "e".repeat(64), "prospective-v1", null,
                    "https://fixture.test/provenance", "fixture-rights-v1")).block()).isTrue();
            assertThat(store.save(new ProspectiveObservation(ProspectiveObservation.Type.CORPORATE_ACTION,
                    KEY, "RELIANCE", "fixture", "action-1", "https://fixture.test/action",
                    null, null, null, new BigDecimal("2"), "shares/new-share", null, null,
                    "SPLIT", "f".repeat(64), "prospective-v1", null,
                    "https://fixture.test/provenance", "fixture-rights-v1")).block()).isTrue();
            assertThat(store.count().block()).isEqualTo(4L);
            assertThat(store.health("fixture").block().lastSuccessfulCollection()).isNotNull();
            assertThatThrownBy(() -> store.save(price("c".repeat(64), null,
                    first.sourceEventAt())).block()).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> store.save(price("d".repeat(64), id,
                    Instant.now().plusSeconds(3600))).block()).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> database.sql("DELETE FROM prospective_observations")
                    .fetch().rowsUpdated().block()).isInstanceOf(RuntimeException.class);
            assertThat(database.sql("SELECT count(*) AS n FROM historical_news WHERE article_id='legacy'")
                    .map((row, meta) -> row.get("n", Long.class)).one().block()).isEqualTo(1L);
            // A new store instance sees the durable record after process restart.
            assertThat(new ProspectiveObservationStore(database,
                    new ProspectiveSourcePermissions(Map.of("fixture", grant))).save(first).block()).isFalse();
            database.sql("""
                    INSERT INTO prospective_observations(observation_id,observation_type,security_key,ticker,
                      source_id,source_record_id,source_url,first_seen_at,ingested_at,headline,publisher,
                      raw_sha256,schema_version,provenance_ref,permission_ref)
                    VALUES (:id,'NEWS',:security,'RELIANCE','fixture','clock-test',
                      'https://fixture.test/clock','2000-01-01T00:00:00Z','2000-01-01T00:00:00Z',
                      'Synthetic clock test','Fixture',:hash,'prospective-v1',
                      'https://fixture.test/provenance','fixture-rights-v1')
                    """).bind("id", "9".repeat(64)).bind("security", KEY)
                    .bind("hash", "8".repeat(64)).fetch().rowsUpdated().block();
            assertThat(database.sql("SELECT first_seen_at > :threshold AS current, " +
                            "first_seen_at=ingested_at AS same FROM prospective_observations " +
                            "WHERE observation_id=:id")
                    .bind("id", "9".repeat(64))
                    .bind("threshold", Instant.now().minusSeconds(300).atOffset(java.time.ZoneOffset.UTC))
                    .map((row, meta) -> row.get("current", Boolean.class)
                            && row.get("same", Boolean.class)).one().block()).isTrue();
        }
    }

    @Test
    void missingRightsAndWrongSecurityMappingFailBeforePersistence() {
        var row = price("a".repeat(64), null, Instant.parse("2020-01-01T10:00:00Z"));
        var denied = new ProspectiveSourcePermissions();
        assertThatThrownBy(() -> denied.require(row)).isInstanceOf(IllegalArgumentException.class);
        var wrong = new ProspectiveSourcePermissions(Map.of("fixture",
                new ProspectiveSourcePermissions.Grant("fixture-rights-v1",
                        "https://fixture.test/provenance", Set.of(ProspectiveObservation.Type.PRICE),
                        Map.of(KEY, "WRONG"))));
        assertThatThrownBy(() -> wrong.require(row)).isInstanceOf(IllegalArgumentException.class);
        var inconsistent = new ProspectiveObservation(row.type(), row.securityKey(), row.ticker(),
                row.sourceId(), row.sourceRecordId(), row.sourceUrl(), row.sourceEventAt(),
                "2020-01-01T11:00:00Z", "UTC", row.measurement(), row.measurementUnit(),
                row.headline(), row.publisher(), row.actionType(), row.rawSha256(), row.schemaVersion(),
                row.supersedesId(), row.provenanceRef(), row.permissionRef());
        assertThatThrownBy(() -> new ProspectiveObservationStore(null, wrong).save(inconsistent).block())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("normalization mismatch");
    }

    private static ProspectiveObservation price(String hash, String supersedes, Instant sourceTime) {
        return new ProspectiveObservation(ProspectiveObservation.Type.PRICE, KEY, "RELIANCE",
                "fixture", "record-1", "https://fixture.test/price", sourceTime,
                sourceTime.toString(), "UTC", new BigDecimal("100.25"), "INR/share",
                null, null, null, hash, "prospective-v1", supersedes,
                "https://fixture.test/provenance", "fixture-rights-v1");
    }
}
