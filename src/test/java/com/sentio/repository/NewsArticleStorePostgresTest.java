package com.sentio.repository;

import com.sentio.model.NewsArticleResponse;
import com.sentio.model.SentimentLabel;
import com.sentio.model.SentimentResult;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.r2dbc.core.DatabaseClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;

import java.time.Instant;
import java.util.List;

import static io.r2dbc.spi.ConnectionFactoryOptions.DATABASE;
import static io.r2dbc.spi.ConnectionFactoryOptions.DRIVER;
import static io.r2dbc.spi.ConnectionFactoryOptions.HOST;
import static io.r2dbc.spi.ConnectionFactoryOptions.PASSWORD;
import static io.r2dbc.spi.ConnectionFactoryOptions.PORT;
import static io.r2dbc.spi.ConnectionFactoryOptions.USER;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class NewsArticleStorePostgresTest {
    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static NewsArticleStore store;
    private static io.r2dbc.spi.ConnectionFactory connectionFactory;

    @BeforeAll
    static void migrateAndConnect() {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").load().migrate();
        connectionFactory = ConnectionFactories.get(ConnectionFactoryOptions.builder()
                .option(DRIVER, "postgresql")
                .option(HOST, POSTGRES.getHost())
                .option(PORT, POSTGRES.getFirstMappedPort())
                .option(DATABASE, POSTGRES.getDatabaseName())
                .option(USER, POSTGRES.getUsername())
                .option(PASSWORD, POSTGRES.getPassword())
                .build());
        store = new NewsArticleStore(DatabaseClient.create(connectionFactory));
    }

    @BeforeEach
    void clearRows() {
        DatabaseClient.create(connectionFactory)
                .sql("DELETE FROM news_articles").fetch().rowsUpdated().block();
    }

    @Test
    void storesProvenanceAndKeepsMissingPublicationTimeNull() {
        SentimentResult result = result("id-1", "Market source", null, "https://example.test/article");
        assertThat(store.saveIfAbsent(result).block()).isTrue();

        List<NewsArticleResponse> rows = store.search(new NewsSearch("AAPL", null, null, null,
                null, 10, null, null)).collectList().block();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).sourceUrl()).isEqualTo("https://example.test/article");
        assertThat(rows.get(0).sourceName()).isEqualTo("Market source");
        assertThat(rows.get(0).publishedAt()).isNull();
        assertThat(rows.get(0).sentimentLabel()).isEqualTo(SentimentLabel.POSITIVE);
    }

    @Test
    void repeatedInsertAndDuplicateDeliveryAreIdempotent() {
        SentimentResult result = result("id-duplicate", "Wire", Instant.parse("2026-11-04T10:00:00Z"), null);
        assertThat(store.saveIfAbsent(result).block()).isTrue();
        assertThat(store.saveIfAbsent(result).block()).isFalse();
        assertThat(store.search(new NewsSearch(null, null, null, null, null, 10, null, null)).count().block()).isEqualTo(1);
    }

    @Test
    void searchAppliesTickerSentimentTextAndPublicationFilters() {
        store.saveIfAbsent(result("a", "Yahoo Finance", Instant.parse("2026-11-04T10:00:00Z"), null)).block();
        SentimentResult other = result("b", "Yahoo Finance", Instant.parse("2026-11-03T10:00:00Z"), null);
        other.setTicker("MSFT");
        other.setLabel(SentimentLabel.NEGATIVE);
        other.setHeadline("Different company");
        store.saveIfAbsent(other).block();
        List<NewsArticleResponse> rows = store.search(new NewsSearch("AAPL", SentimentLabel.POSITIVE,
                "earnings", Instant.parse("2026-11-04T00:00:00Z"), Instant.parse("2026-11-04T23:59:59Z"),
                10, null, null)).collectList().block();
        assertThat(rows).extracting(NewsArticleResponse::articleId).containsExactly("a");
    }

    @Test
    void keysetPaginationUsesPublicationTimeThenArticleIdWithoutDuplicates() {
        Instant sameTime = Instant.parse("2026-11-04T10:00:00Z");
        store.saveIfAbsent(result("a".repeat(64), "Feed", sameTime, null)).block();
        store.saveIfAbsent(result("b".repeat(64), "Feed", sameTime, null)).block();
        store.saveIfAbsent(result("c".repeat(64), "Feed", sameTime, null)).block();

        List<NewsArticleResponse> first = store.search(new NewsSearch(null, null, null, null, null,
                2, null, null)).collectList().block();
        List<NewsArticleResponse> second = store.search(new NewsSearch(null, null, null, null, null,
                2, first.get(1).publishedAt(), first.get(1).articleId())).collectList().block();

        assertThat(first).extracting(NewsArticleResponse::articleId)
                .containsExactly("c".repeat(64), "b".repeat(64));
        assertThat(second).extracting(NewsArticleResponse::articleId).containsExactly("a".repeat(64));
    }

    private SentimentResult result(String id, String source, Instant publishedAt, String sourceUrl) {
        return SentimentResult.builder().articleId(id).ticker("AAPL").headline("AAPL earnings improve")
                .description("quarterly results").sourceUrl(sourceUrl).sourceName(source)
                .publishedAt(publishedAt).ingestedAt(Instant.parse("2026-11-04T10:01:00Z"))
                .compound(0.5f).label(SentimentLabel.POSITIVE)
                .timestamp(Instant.parse("2026-11-04T10:02:00Z")).modelId("VADER-Java/1.1.1").build();
    }
}
