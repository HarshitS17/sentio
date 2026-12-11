package com.sentio.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.repository.ProspectiveObservationStore;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.r2dbc.core.DatabaseClient;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;

import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Run only by explicit operator opt-in; one <=10-record query into isolated PostgreSQL. */
class GdeltProspectiveLiveSmokeTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "SENTIO_GDELT_LIVE_SMOKE", matches = "true")
    void capturesAndVerifiesRealMetadata() {
        try (GdeltWebClient http = new GdeltWebClient(GdeltWebClient.Settings.fromSystemProperties());
             PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
            postgres.start();
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword()).locations("classpath:db/migration").load().migrate();
            var factory = ConnectionFactories.get(ConnectionFactoryOptions.builder()
                    .option(DRIVER, "postgresql").option(HOST, postgres.getHost())
                    .option(PORT, postgres.getFirstMappedPort()).option(DATABASE, postgres.getDatabaseName())
                    .option(USER, postgres.getUsername()).option(PASSWORD, postgres.getPassword()).build());
            DatabaseClient database = DatabaseClient.create(factory);
            var grant = new ProspectiveSourcePermissions(Map.of(GdeltProspectiveMetadataAdapter.SOURCE_ID,
                    new ProspectiveSourcePermissions.Grant(GdeltProspectiveMetadataAdapter.PERMISSION_REF,
                            GdeltProspectiveMetadataAdapter.PROVENANCE_REF,
                            Set.of(ProspectiveObservation.Type.NEWS),
                            Map.of(GdeltProspectiveCapture.SECURITY, GdeltProspectiveCapture.TICKER))));
            var store = new ProspectiveObservationStore(database, grant);
            var adapter = new GdeltProspectiveMetadataAdapter(
                    http.client(), new ObjectMapper(), Duration.ofSeconds(2), http.deadline());
            var capture = new GdeltProspectiveCapture(adapter, new SecurityRelevance(), grant, store);
            Instant end = Instant.now().minusSeconds(60);
            long started = System.nanoTime();
            GdeltProspectiveCapture.Report report;
            try {
                report = capture.captureOnce(end.minus(Duration.ofDays(1)), end, 10)
                        .block(Duration.ofMinutes(2));
            } catch (RuntimeException failure) {
                String stage = failure instanceof GdeltProspectiveMetadataAdapter.AccessFailure access
                        ? access.kind() + (access.httpStatus() == null ? "" : " HTTP " + access.httpStatus())
                        + (access.retryAfter() == null ? "" : " Retry-After " + access.retryAfter().toSeconds() + "s")
                        : failure.getClass().getSimpleName();
                System.out.printf("GDELT live elapsed_ms=%d failure=%s%n",
                        Duration.ofNanos(System.nanoTime() - started).toMillis(), stage);
                throw failure;
            }
            System.out.printf("GDELT live elapsed_ms=%d retrieved=%d inserted=%d duplicates=%d rejected=%d reasons=%s%n",
                    Duration.ofNanos(System.nanoTime() - started).toMillis(), report.retrieved(),
                    report.inserted(), report.duplicates(), report.rejected(), report.rejections());
            assertThat(report.inserted()).as("At least one issuer-matched real metadata item")
                    .isGreaterThan(0);
            assertThat(store.count().block()).isEqualTo((long) report.inserted());
            var stored = database.sql("""
                    SELECT source_id,security_key,source_event_at,first_seen_at,ingested_at,
                           source_record_id,source_url,source_timestamp_text,source_timezone,
                           headline,publisher,raw_sha256,schema_version,provenance_ref,permission_ref
                    FROM prospective_observations LIMIT 1
                    """).map((row, meta) -> new ProspectiveObservation(
                    ProspectiveObservation.Type.NEWS, row.get("security_key", String.class),
                    GdeltProspectiveCapture.TICKER, row.get("source_id", String.class),
                    row.get("source_record_id", String.class), row.get("source_url", String.class),
                    row.get("source_event_at", OffsetDateTime.class).toInstant(),
                    row.get("source_timestamp_text", String.class), row.get("source_timezone", String.class),
                    null, null, row.get("headline", String.class), row.get("publisher", String.class),
                    null, row.get("raw_sha256", String.class), row.get("schema_version", String.class),
                    null, row.get("provenance_ref", String.class), row.get("permission_ref", String.class)))
                    .one().block();
            assertThat(stored.sourceId()).isEqualTo(GdeltProspectiveMetadataAdapter.SOURCE_ID);
            assertThat(stored.securityKey()).isEqualTo(GdeltProspectiveCapture.SECURITY);
            assertThat(stored.sourceEventAt()).isBefore(Instant.now());
            assertThat(store.save(stored).block()).isFalse();
            assertThat(database.sql("SELECT bool_and(first_seen_at=ingested_at AND " +
                            "source_event_at<=ingested_at) AS valid FROM prospective_observations")
                    .map((row, meta) -> row.get("valid", Boolean.class)).one().block()).isTrue();
        }
    }
}
