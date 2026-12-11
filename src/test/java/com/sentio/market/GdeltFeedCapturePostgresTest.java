package com.sentio.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.repository.ProspectiveObservationStore;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class GdeltFeedCapturePostgresTest {
    @Test void feedGrantIssuerPersistenceReplayAndCutoff() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
            postgres.start();
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword()).locations("classpath:db/migration").load().migrate();
            var factory = ConnectionFactories.get(ConnectionFactoryOptions.builder()
                    .option(DRIVER, "postgresql").option(HOST, postgres.getHost())
                    .option(PORT, postgres.getFirstMappedPort()).option(DATABASE, postgres.getDatabaseName())
                    .option(USER, postgres.getUsername()).option(PASSWORD, postgres.getPassword()).build());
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
            var calls = new AtomicInteger();
            String xml = """
                    <rss><channel><lastBuildDate>Thu, 26 Nov 2026 10:00:00 GMT</lastBuildDate>
                    <item><title>Reliance Industries reports earnings</title>
                    <link>https://publisher.example/story</link><description>BODY MUST NOT PERSIST</description></item>
                    <item><title>Tata Consultancy Services reports earnings</title>
                    <link>https://publisher.example/tcs</link></item>
                    <item><title>Infosys reports earnings</title>
                    <link>https://publisher.example/infy</link></item>
                    <item><title>HDFC Bank reports earnings</title>
                    <link>https://publisher.example/hdfc</link></item>
                    <item><title>ICICI Bank reports earnings</title>
                    <link>https://publisher.example/icici</link></item>
                    <item><title>Reliance Retail expands stores</title>
                    <link>https://publisher.example/ambiguous</link></item>
                    </channel></rss>
                    """;
            WebClient client = WebClient.builder().exchangeFunction(request -> {
                calls.incrementAndGet();
                return Mono.just(ClientResponse.create(org.springframework.http.HttpStatus.OK)
                        .body(xml).build());
            }).build();
            var feed = new GdeltArticleListFeedAdapter(client, Duration.ofSeconds(5));
            var capture = new GdeltProspectiveCapture(new GdeltProspectiveMetadataAdapter(
                    WebClient.builder().build(), new ObjectMapper()), new SecurityRelevance(), grant, store);
            var first = capture.captureFeedOnce(feed, 10).block();
            assertThat(first.feedEntries()).isEqualTo(6);
            assertThat(first.capture().inserted()).isEqualTo(5);
            assertThat(first.capture().rejections()).contains("AMBIGUOUS_ALIAS");
            var replay = capture.captureFeedOnce(feed, 10).block();
            assertThat(replay.capture().duplicates()).isEqualTo(5);
            assertThat(calls).hasValue(2);
            assertThat(store.count().block()).isEqualTo(5);
            Instant beforeReceipt = Instant.now().minus(Duration.ofMinutes(1));
            assertThat(database.sql("""
                    SELECT count(*) AS n, count(DISTINCT security_key) AS issuers,
                           min(first_seen_at) AS first_seen,
                           min(ingested_at) AS ingested, min(source_event_at) AS source_time,
                           min(headline) AS headline, min(source_id) AS source_id,
                           min(permission_ref) AS permission_ref
                    FROM prospective_observations
                    """).map((row, meta) -> {
                assertThat(row.get("n", Long.class)).isEqualTo(5L);
                assertThat(row.get("issuers", Long.class)).isEqualTo(5L);
                Instant firstSeen = row.get("first_seen", OffsetDateTime.class).toInstant();
                assertThat(firstSeen).isAfter(beforeReceipt);
                assertThat(firstSeen).isEqualTo(row.get("ingested", OffsetDateTime.class).toInstant());
                assertThat(row.get("source_time", OffsetDateTime.class).toInstant())
                        .isEqualTo(Instant.parse("2026-11-26T10:00:00Z"));
                assertThat(row.get("source_id", String.class)).isEqualTo(GdeltArticleListFeedAdapter.SOURCE_ID);
                assertThat(row.get("permission_ref", String.class)).isEqualTo(GdeltArticleListFeedAdapter.PERMISSION_REF);
                assertThat(row.get("headline", String.class)).doesNotContain("BODY MUST NOT PERSIST");
                return true;
            }).one().block()).isTrue();
            assertThat(database.sql("SELECT count(*) AS n FROM prospective_observations WHERE ingested_at<=:cutoff")
                    .bind("cutoff", beforeReceipt.atOffset(java.time.ZoneOffset.UTC))
                    .map((row, meta) -> row.get("n", Long.class)).one().block()).isZero();
            String undatedXml = """
                    <rss><channel><item><title>Infosys announces board meeting</title>
                    <link>https://publisher.example/undated</link></item></channel></rss>
                    """;
            WebClient undatedClient = WebClient.builder().exchangeFunction(request -> Mono.just(
                    ClientResponse.create(org.springframework.http.HttpStatus.OK)
                            .body(undatedXml).build())).build();
            var undatedFeed = new GdeltArticleListFeedAdapter(undatedClient, Duration.ofSeconds(5));
            assertThat(capture.captureFeedOnce(undatedFeed, 10).block().capture().inserted()).isEqualTo(1);
            assertThat(database.sql("""
                    SELECT count(*) AS n FROM prospective_observations
                    WHERE source_url='https://publisher.example/undated'
                      AND source_event_at IS NULL AND source_timestamp_text IS NULL
                      AND source_timezone IS NULL AND first_seen_at=ingested_at
                    """).map((row, meta) -> row.get("n", Long.class)).one().block()).isEqualTo(1L);
            assertThatThrownBy(() -> database.sql("DELETE FROM prospective_observations")
                    .fetch().rowsUpdated().block()).isInstanceOf(RuntimeException.class);
        }
    }

    @Test void missingGrantStopsBeforeNetwork() {
        var calls = new AtomicInteger();
        WebClient client = WebClient.builder().exchangeFunction(request -> {
            calls.incrementAndGet();
            return Mono.just(ClientResponse.create(org.springframework.http.HttpStatus.OK).body("<rss/>").build());
        }).build();
        var feed = new GdeltArticleListFeedAdapter(client, Duration.ofSeconds(5));
        var noGrant = new ProspectiveSourcePermissions();
        var capture = new GdeltProspectiveCapture(new GdeltProspectiveMetadataAdapter(
                WebClient.builder().build(), new ObjectMapper()), new SecurityRelevance(), noGrant, null);
        assertThatThrownBy(() -> capture.captureFeedOnce(feed, 10).block())
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).hasValue(0);
        var partialGrant = new ProspectiveSourcePermissions(Map.of(GdeltArticleListFeedAdapter.SOURCE_ID,
                new ProspectiveSourcePermissions.Grant(GdeltArticleListFeedAdapter.PERMISSION_REF,
                        GdeltArticleListFeedAdapter.PROVENANCE_REF,
                        Set.of(ProspectiveObservation.Type.NEWS),
                        Map.of(GdeltProspectiveCapture.SECURITY, GdeltProspectiveCapture.TICKER))));
        var partialCapture = new GdeltProspectiveCapture(new GdeltProspectiveMetadataAdapter(
                WebClient.builder().build(), new ObjectMapper()), new SecurityRelevance(), partialGrant, null);
        assertThatThrownBy(() -> partialCapture.captureFeedOnce(feed, 10).block())
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).hasValue(0);
    }
}
