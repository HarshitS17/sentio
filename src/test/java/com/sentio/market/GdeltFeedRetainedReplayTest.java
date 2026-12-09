package com.sentio.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.repository.ProspectiveObservationStore;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.web.reactive.function.client.WebClient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Offline replay of a retained RSS file; this test has no network client. */
class GdeltFeedRetainedReplayTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "SENTIO_GDELT_FEED_REPLAY_ONLY", matches = "true")
    void replaysSnapshotWithoutHttp() throws Exception {
        Path file = Path.of(required("SENTIO_GDELT_FEED_SNAPSHOT"));
        byte[] bytes = Files.readAllBytes(file);
        var manifest = new ObjectMapper().readTree(Files.readString(Path.of(file + ".json")));
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))
                .isEqualTo(manifest.path("sha256").asText());
        assertThat(manifest.path("source_url").asText()).isEqualTo(GdeltArticleListFeedAdapter.FEED_URL);

        var factory = ConnectionFactories.get(ConnectionFactoryOptions.builder()
                .option(DRIVER, "postgresql")
                .option(HOST, required("SENTIO_M58_DB_HOST"))
                .option(PORT, Integer.parseInt(required("SENTIO_M58_DB_PORT")))
                .option(DATABASE, "sentio_m58")
                .option(USER, required("SENTIO_M58_DB_USER"))
                .option(PASSWORD, required("SENTIO_M58_DB_PASSWORD")).build());
        DatabaseClient database = DatabaseClient.create(factory);
        var matcher = new IndiaFirstIssuerMatcher(new NseSecurityCatalog(), new SecurityRelevance());
        var grant = new ProspectiveSourcePermissions(Map.of(GdeltArticleListFeedAdapter.SOURCE_ID,
                new ProspectiveSourcePermissions.Grant(GdeltArticleListFeedAdapter.PERMISSION_REF,
                        GdeltArticleListFeedAdapter.PROVENANCE_REF,
                        Set.of(ProspectiveObservation.Type.NEWS),
                        matcher.enabled().stream().collect(java.util.stream.Collectors.toMap(
                                NseSecurityCatalog.NseSecurity::canonicalKey,
                                NseSecurityCatalog.NseSecurity::symbol)))));
        var store = new ProspectiveObservationStore(database, grant);
        long before = store.count().block();
        var adapter = new GdeltArticleListFeedAdapter(WebClient.builder().build(), Duration.ofSeconds(5));
        var capture = new GdeltProspectiveCapture(new GdeltProspectiveMetadataAdapter(
                WebClient.builder().build(), new ObjectMapper()), new SecurityRelevance(), grant, store);
        var report = capture.captureRetainedFeed(adapter.parse(bytes, 10)).block();
        long after = store.count().block();
        assertThat(after - before).isEqualTo(report.capture().inserted());
        assertThat(report.feedEntries()).isEqualTo(4839);
        assertThat(report.coverage().ambiguous()).isEqualTo(1);
        assertThat(report.capture().rejections()).containsExactly("AMBIGUOUS_ALIAS");
        System.out.printf("GDELT retained_replay entries=%d candidates=%d inserted=%d duplicates=%d "
                        + "rejected=%d rows_before=%d rows_after=%d%n",
                report.feedEntries(), report.capture().retrieved(), report.capture().inserted(),
                report.capture().duplicates(), report.capture().rejected(), before, after);
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalStateException(key + " is required");
        return value;
    }
}
