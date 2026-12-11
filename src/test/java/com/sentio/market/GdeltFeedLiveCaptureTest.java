package com.sentio.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.repository.ProspectiveObservationStore;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Explicit one-shot operator test; use an isolated, persistent local PostgreSQL volume. */
class GdeltFeedLiveCaptureTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "SENTIO_GDELT_FEED_LIVE_SMOKE", matches = "true")
    void capturesOneOfficialFeedAndVerifiesV8() {
        String host = required("SENTIO_M58_DB_HOST");
        int port = Integer.parseInt(required("SENTIO_M58_DB_PORT"));
        String user = required("SENTIO_M58_DB_USER");
        String password = required("SENTIO_M58_DB_PASSWORD");
        String databaseName = "sentio_m58";
        String jdbc = "jdbc:postgresql://" + host + ":" + port + "/" + databaseName;
        Flyway.configure().dataSource(jdbc, user, password)
                .locations("classpath:db/migration").load().migrate();
        var factory = ConnectionFactories.get(ConnectionFactoryOptions.builder()
                .option(DRIVER, "postgresql").option(HOST, host)
                .option(PORT, port).option(DATABASE, databaseName)
                .option(USER, user).option(PASSWORD, password).build());
        DatabaseClient database = DatabaseClient.create(factory);
        var grant = new ProspectiveSourcePermissions(Map.of(GdeltArticleListFeedAdapter.SOURCE_ID,
                new ProspectiveSourcePermissions.Grant(GdeltArticleListFeedAdapter.PERMISSION_REF,
                        GdeltArticleListFeedAdapter.PROVENANCE_REF,
                        Set.of(ProspectiveObservation.Type.NEWS),
                        new IndiaFirstIssuerMatcher(new NseSecurityCatalog(), new SecurityRelevance())
                                .enabled().stream().collect(java.util.stream.Collectors.toMap(
                                        NseSecurityCatalog.NseSecurity::canonicalKey,
                                        NseSecurityCatalog.NseSecurity::symbol)))));
        var store = new ProspectiveObservationStore(database, grant);
        long before = sourceCount(database);
        AtomicReference<Path> snapshotFile = new AtomicReference<>();
        try (GdeltWebClient http = GdeltWebClient.articleListFeed(
                GdeltWebClient.Settings.fromSystemProperties())) {
            var feed = new GdeltArticleListFeedAdapter(http.client(), http.deadline(), snapshot -> {
                try {
                    Path directory = Path.of("research", "snapshots");
                    Files.createDirectories(directory);
                    String name = "gdelt-gal-" + snapshot.retrievedAt().toString()
                            .replace(':', '-') + ".rss";
                    Path file = directory.resolve(name);
                    Files.write(file, snapshot.body(), StandardOpenOption.CREATE_NEW);
                    String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(snapshot.body()));
                    String manifest = new ObjectMapper().writeValueAsString(Map.of(
                            "source_url", GdeltArticleListFeedAdapter.FEED_URL,
                            "retrieved_at", snapshot.retrievedAt().toString(),
                            "http_status", snapshot.httpStatus(), "sha256", sha,
                            "bytes", snapshot.body().length));
                    Files.writeString(Path.of(file + ".json"), manifest + "\n",
                            StandardOpenOption.CREATE_NEW);
                    snapshotFile.set(file);
                    System.out.printf("GDELT snapshot file=%s sha256=%s bytes=%d%n",
                            file, sha, snapshot.body().length);
                } catch (Exception failure) {
                    throw new IllegalStateException("Could not retain GDELT metadata snapshot", failure);
                }
            });
            var capture = new GdeltProspectiveCapture(new GdeltProspectiveMetadataAdapter(
                    WebClient.builder().build(), new ObjectMapper()),
                    new SecurityRelevance(), grant, store);
            long started = System.nanoTime();
            GdeltProspectiveCapture.FeedReport report;
            try {
                report = capture.captureFeedOnce(feed, 10).block(Duration.ofSeconds(95));
            } catch (RuntimeException error) {
                String failure = error instanceof GdeltArticleListFeedAdapter.FeedFailure access
                        ? access.kind() + (access.httpStatus() == null ? "" : " HTTP " + access.httpStatus())
                        + (access.retryAfter() == null ? "" : " Retry-After " + access.retryAfter().toSeconds() + "s")
                        : error.getClass().getSimpleName();
                System.out.printf("GDELT feed elapsed_ms=%d failure=%s%n",
                        Duration.ofNanos(System.nanoTime() - started).toMillis(), failure);
                throw error;
            }
            var counts = report.capture();
            System.out.printf("GDELT feed http=%d elapsed_ms=%d entries=%d issuer_prefiltered=%d "
                            + "candidates=%d inserted=%d duplicates=%d rejected=%d reasons=%s "
                            + "title_matches=%s ambiguous=%d unmatched=%d other_rejected=%d%n",
                    report.httpStatus(), Duration.ofNanos(System.nanoTime() - started).toMillis(),
                    report.feedEntries(), report.issuerPrefiltered(), counts.retrieved(),
                    counts.inserted(), counts.duplicates(), counts.rejected(), counts.rejections(),
                    report.coverage().titleMatchesByIssuer(), report.coverage().ambiguous(),
                    report.coverage().unmatched(), report.coverage().otherRejected());
            long after = sourceCount(database);
            assertThat(after - before).isEqualTo(counts.inserted());
            assertThat(snapshotFile.get()).isNotNull();
            byte[] retained;
            try { retained = Files.readAllBytes(snapshotFile.get()); }
            catch (java.io.IOException failure) { throw new IllegalStateException("Snapshot replay unavailable", failure); }
            var replay = capture.captureRetainedFeed(feed.parse(retained, 10)).block();
            assertThat(replay.capture().inserted()).isZero();
            assertThat(replay.capture().duplicates()).isEqualTo(counts.inserted() + counts.duplicates());
            assertThat(sourceCount(database)).isEqualTo(after);
            System.out.printf("GDELT local_replay duplicates=%d new_rows=0%n",
                    replay.capture().duplicates());
            if (counts.inserted() > 0) {
                assertThat(database.sql("""
                        SELECT count(*) AS n, bool_and(first_seen_at=ingested_at
                            AND (source_event_at IS NULL OR source_event_at<=ingested_at)
                            AND source_id='GDELT_GAL_RSS'
                            AND ((security_key='NSE_EQ|INE002A01018' AND ticker='RELIANCE')
                              OR (security_key='NSE_EQ|INE467B01029' AND ticker='TCS')
                              OR (security_key='NSE_EQ|INE009A01021' AND ticker='INFY')
                              OR (security_key='NSE_EQ|INE040A01034' AND ticker='HDFCBANK')
                              OR (security_key='NSE_EQ|INE090A01021' AND ticker='ICICIBANK'))
                            AND permission_ref=:permission AND provenance_ref=:provenance) AS valid,
                            min(ingested_at) AS first_ingested
                        FROM prospective_observations WHERE source_id='GDELT_GAL_RSS'
                        """).bind("permission", GdeltArticleListFeedAdapter.PERMISSION_REF)
                        .bind("provenance", GdeltArticleListFeedAdapter.PROVENANCE_REF)
                        .map((row, meta) -> {
                            assertThat(row.get("n", Long.class)).isEqualTo(after);
                            assertThat(row.get("valid", Boolean.class)).isTrue();
                            assertThat(row.get("first_ingested", OffsetDateTime.class)).isNotNull();
                            return true;
                        }).one().block()).isTrue();
            }
            assertThat(counts.inserted()).as("At least one real issuer-matched V8 observation")
                    .isGreaterThan(0);
        }
    }

    private static long sourceCount(DatabaseClient database) {
        return database.sql("SELECT count(*) AS n FROM prospective_observations WHERE source_id='GDELT_GAL_RSS'")
                .map((row, meta) -> row.get("n", Long.class)).one().block();
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalStateException(key + " is required");
        return value;
    }
}
