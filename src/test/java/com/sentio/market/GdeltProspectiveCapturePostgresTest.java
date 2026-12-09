package com.sentio.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.repository.ProspectiveObservationStore;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.r2dbc.core.DatabaseClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;

import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@Testcontainers(disabledWithoutDocker = true)
class GdeltProspectiveCapturePostgresTest {
    @Test
    void syntheticMetadataPersistsAndReplaysWithoutPublisherBody() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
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
            var source = mock(GdeltProspectiveMetadataAdapter.class);
            String fixture = """
                    {"articles":[{"title":"Reliance Industries reports earnings",
                      "url":"https://publisher.example/story", "domain":"publisher.example",
                      "seendate":"20200101T100000Z", "body":"SYNTHETIC BODY MUST NOT PERSIST"}]}
                    """;
            var parsed = new GdeltProspectiveMetadataAdapter(
                    org.springframework.web.reactive.function.client.WebClient.builder().build(),
                    new ObjectMapper()).parse(fixture, 1);
            Instant from = Instant.parse("2020-01-01T00:00:00Z");
            Instant to = Instant.parse("2020-01-02T00:00:00Z");
            when(source.fetch(from, to, 1)).thenReturn(Mono.just(parsed));
            var capture = new GdeltProspectiveCapture(source, new SecurityRelevance(), grant,
                    new ProspectiveObservationStore(database, grant));
            assertThat(capture.captureOnce(from, to, 1).block().inserted()).isEqualTo(1);
            assertThat(capture.captureOnce(from, to, 1).block().duplicates()).isEqualTo(1);
            assertThat(database.sql("""
                    SELECT count(*) AS n, min(first_seen_at) AS first_seen,
                           min(ingested_at) AS ingested, min(source_event_at) AS source_seen,
                           min(headline) AS headline
                    FROM prospective_observations WHERE source_id='GDELT_DOC_2'
                    """).map((row, meta) -> {
                assertThat(row.get("n", Long.class)).isEqualTo(1L);
                assertThat(row.get("first_seen", OffsetDateTime.class))
                        .isEqualTo(row.get("ingested", OffsetDateTime.class));
                assertThat(row.get("source_seen", OffsetDateTime.class).toInstant()).isEqualTo(
                        Instant.parse("2020-01-01T10:00:00Z"));
                assertThat(row.get("headline", String.class)).doesNotContain("SYNTHETIC BODY");
                return true;
            }).one().block()).isTrue();
        }
    }
}
