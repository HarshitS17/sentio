package com.sentio.repository;

import com.sentio.model.NewsArticleResponse;
import com.sentio.model.SentimentResult;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** R2DBC persistence for a news article and its score in one atomic row. */
@Repository
@RequiredArgsConstructor
public class NewsArticleStore {
    private final DatabaseClient databaseClient;

    /** Unique article_id makes retries and duplicate Kafka deliveries idempotent. */
    public Mono<Boolean> saveIfAbsent(SentimentResult result) {
        var statement = databaseClient.sql("""
                INSERT INTO news_articles (
                    article_id, ticker, title, description, source_url, source_name,
                    published_at, ingested_at, sentiment_score, sentiment_label,
                    sentiment_scored_at, sentiment_model
                ) VALUES (
                    :articleId, :ticker, :title, :description, :sourceUrl, :sourceName,
                    :publishedAt, :ingestedAt, :score, :label, :scoredAt, :modelId
                ) ON CONFLICT (article_id) DO NOTHING
                """)
                .bind("articleId", result.getArticleId())
                .bind("ticker", result.getTicker())
                .bind("title", result.getHeadline())
                .bind("score", result.getCompound())
                .bind("label", result.getLabel().name())
                .bind("scoredAt", offset(result.getTimestamp()))
                .bind("modelId", result.getModelId() == null ? "VADER-Java/1.1.1" : result.getModelId());
        statement = bindNullable(statement, "description", result.getDescription(), String.class);
        statement = bindNullable(statement, "sourceUrl", result.getSourceUrl(), String.class);
        statement = bindNullable(statement, "sourceName", result.getSourceName(), String.class);
        statement = bindNullable(statement, "publishedAt", offset(result.getPublishedAt()), OffsetDateTime.class);
        statement = bindNullable(statement, "ingestedAt", offset(result.getIngestedAt()), OffsetDateTime.class);
        return statement.fetch().rowsUpdated().map(rows -> rows > 0);
    }

    public Flux<NewsArticleResponse> search(NewsSearch search) {
        StringBuilder sql = new StringBuilder("""
                SELECT article_id, ticker, title, description, source_url, source_name,
                       published_at, ingested_at, sentiment_score, sentiment_label,
                       sentiment_scored_at, sentiment_model,
                       COALESCE(published_at, ingested_at) AS sort_time
                FROM news_articles WHERE 1 = 1
                """);
        if (search.ticker() != null) sql.append(" AND ticker = :ticker");
        if (search.sentiment() != null) sql.append(" AND sentiment_label = :sentiment");
        if (search.query() != null) sql.append(" AND POSITION(LOWER(:query) IN LOWER(title)) > 0");
        if (search.from() != null) sql.append(" AND published_at >= :fromTime");
        if (search.to() != null) sql.append(" AND published_at <= :toTime");
        if (search.cursorSortTime() != null) {
            sql.append(" AND (COALESCE(published_at, ingested_at), article_id) < (:cursorTime, :cursorId)");
        }
        sql.append(" ORDER BY COALESCE(published_at, ingested_at) DESC, article_id DESC LIMIT :limit");

        var statement = databaseClient.sql(sql.toString());
        if (search.ticker() != null) statement = statement.bind("ticker", search.ticker());
        if (search.sentiment() != null) statement = statement.bind("sentiment", search.sentiment().name());
        if (search.query() != null) statement = statement.bind("query", search.query());
        if (search.from() != null) statement = statement.bind("fromTime", offset(search.from()));
        if (search.to() != null) statement = statement.bind("toTime", offset(search.to()));
        if (search.cursorSortTime() != null) {
            statement = statement.bind("cursorTime", offset(search.cursorSortTime()))
                    .bind("cursorId", search.cursorArticleId());
        }
        statement = statement.bind("limit", search.limit());

        return statement.map((row, metadata) -> new NewsArticleResponse(
                row.get("article_id", String.class),
                row.get("ticker", String.class),
                row.get("title", String.class),
                row.get("description", String.class),
                row.get("source_url", String.class),
                row.get("source_name", String.class),
                instant(row.get("published_at", OffsetDateTime.class)),
                instant(row.get("ingested_at", OffsetDateTime.class)),
                row.get("sentiment_score", Float.class),
                com.sentio.model.SentimentLabel.valueOf(row.get("sentiment_label", String.class)),
                instant(row.get("sentiment_scored_at", OffsetDateTime.class)),
                row.get("sentiment_model", String.class)
        )).all();
    }

    private static <T> DatabaseClient.GenericExecuteSpec bindNullable(
            DatabaseClient.GenericExecuteSpec statement, String name, T value, Class<T> type) {
        return value == null ? statement.bindNull(name, type) : statement.bind(name, value);
    }

    private static OffsetDateTime offset(java.time.Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static java.time.Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }
}
