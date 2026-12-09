package com.sentio.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.market.HistoricalNewsArticle;
import com.sentio.market.SecurityRelevance;
import com.sentio.market.FinancialEventClassifier;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.HashMap;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Repository
@RequiredArgsConstructor
public class HistoricalNewsStore {
    private final DatabaseClient database;
    private final ObjectMapper mapper = new ObjectMapper();

    /** Never update first_ingested_at on replay or backfill reruns. */
    public Mono<Boolean> saveIfAbsent(HistoricalNewsArticle article) {
        var sql = database.sql("""
                INSERT INTO historical_news (article_id,security_key,story_id,headline,publisher,
                    source_url,published_at,provider_available_at,first_ingested_at,observed_live,
                    provider,license_status,match_quality,sentiment_score,sentiment_model)
                VALUES (:id,:security,:story,:headline,:publisher,:url,:published,:available,
                    :ingested,:live,:provider,:license,:match,:score,:model)
                ON CONFLICT (article_id) DO NOTHING
                """)
                .bind("id", article.articleId()).bind("security", article.securityKey())
                .bind("story", article.storyId()).bind("headline", article.headline())
                .bind("publisher", article.publisher()).bind("url", article.sourceUrl().toString())
                .bind("ingested", offset(article.firstIngestedAt()))
                .bind("live", article.observedLive()).bind("provider", article.provider())
                .bind("license", article.licenseStatus().name()).bind("match", article.matchQuality().name());
        sql = nullable(sql, "published", article.publishedAt() == null ? null : offset(article.publishedAt()), OffsetDateTime.class);
        sql = nullable(sql, "available", article.providerAvailableAt() == null ? null : offset(article.providerAvailableAt()), OffsetDateTime.class);
        sql = nullable(sql, "score", article.sentimentScore(), Float.class);
        sql = nullable(sql, "model", article.sentimentModel(), String.class);
        return sql.fetch().rowsUpdated().map(count -> count > 0);
    }

    /** Append rule outputs after article persistence. Exact replay is harmless. */
    public Mono<Void> saveIntelligence(String articleId, String headline, java.time.Instant classifiedAt,
                                       List<SecurityRelevance.Resolution> resolutions,
                                       List<FinancialEventClassifier.Detection> detections) {
        // The classifier and database clocks may differ. GREATEST below preserves the
        // immutable ingested_at >= classified_at invariant without backdating ingestion.
        return database.sql("SELECT headline FROM historical_news WHERE article_id=:id")
                .bind("id", articleId).map((row, metadata) -> row.get("headline", String.class)).one()
                .switchIfEmpty(Mono.error(new IllegalStateException("Article disappeared before classification")))
                .flatMap(stored -> stored.equals(headline) ? Mono.empty()
                        : Mono.error(new IllegalStateException("Article URL was reused with changed content")))
                .thenMany(Flux.fromIterable(resolutions).concatMap(r -> database.sql("""
                    INSERT INTO news_entity_revisions (article_id,security_key,resolver_version,
                        classified_at,ingested_at,evidence,match_method,role,quality,ambiguous)
                    VALUES (:article,:security,:version,:at,GREATEST(clock_timestamp(),:at),
                        :evidence,:method,:role,:quality,:ambiguous)
                    ON CONFLICT DO NOTHING
                    """)
                .bind("article", articleId).bind("security", r.securityKey())
                .bind("version", r.version()).bind("at", offset(classifiedAt))
                .bind("evidence", r.evidence()).bind("method", r.method())
                .bind("role", r.role().name()).bind("quality", r.quality().name())
                .bind("ambiguous", r.ambiguous()).fetch().rowsUpdated())).then()
            .thenMany(Flux.fromIterable(resolutions).filter(r -> !r.ambiguous())
                .concatMap(r -> database.sql("""
                    INSERT INTO news_classification_runs (article_id,security_key,classifier_version,
                        classified_at,ingested_at,event_count)
                    VALUES (:article,:security,:version,:at,GREATEST(clock_timestamp(),:at),:count)
                    ON CONFLICT DO NOTHING
                    """)
                    .bind("article", articleId).bind("security", r.securityKey())
                    .bind("version", FinancialEventClassifier.VERSION).bind("at", offset(classifiedAt))
                    .bind("count", (int) detections.stream().filter(d -> d.securityKeys().contains(r.securityKey())).count())
                    .fetch().rowsUpdated())).then()
            .thenMany(Flux.fromIterable(detections).concatMap(d ->
                Flux.fromIterable(d.securityKeys()).concatMap(security -> database.sql("""
                    INSERT INTO news_event_revisions (article_id,security_key,classifier_version,
                        category,evidence_offset,classified_at,ingested_at,evidence,evidence_field,status,phase,quality)
                    VALUES (:article,:security,:version,:category,:position,:at,GREATEST(clock_timestamp(),:at),
                        :evidence,:field,:status,:phase,:quality)
                    ON CONFLICT DO NOTHING
                    """)
                    .bind("article", articleId).bind("security", security)
                    .bind("version", d.classifierVersion()).bind("category", d.category().name())
                    .bind("position", d.offset()).bind("at", offset(d.classifiedAt()))
                    .bind("evidence", d.evidence()).bind("field", d.evidenceField())
                    .bind("status", d.status().name()).bind("phase", d.phase().name())
                    .bind("quality", d.quality()).fetch().rowsUpdated()))).then();
    }

    /** Dual-write only newly observed, fully timestamped source content. */
    public Mono<Void> ensureResearchContent(HistoricalNewsArticle article) {
        if (article.publishedAt() == null || article.providerAvailableAt() == null) return Mono.empty();
        String revisionId = article.articleId() + "-h1";
        return database.sql("SELECT first_ingested_at FROM historical_news WHERE article_id=:id")
                .bind("id", article.articleId())
                .map((row, metadata) -> row.get("first_ingested_at", OffsetDateTime.class))
                .one()
                .switchIfEmpty(Mono.error(new IllegalStateException("Article missing before V5 link")))
                .flatMap(firstIngested -> {
                    var payload = new HashMap<String, Object>();
                    payload.put("content_revision_id", revisionId);
                    payload.put("article_id", article.articleId());
                    payload.put("security_key", article.securityKey());
                    payload.put("story_id", article.storyId());
                    payload.put("headline", article.headline());
                    payload.put("publisher", article.publisher());
                    payload.put("provider", article.provider());
                    payload.put("source_url", article.sourceUrl().toString());
                    payload.put("source_content_hash", sha256(article.headline()));
                    payload.put("published_at", article.publishedAt().toString());
                    payload.put("provider_available_at", article.providerAvailableAt().toString());
                    payload.put("first_ingested_at", firstIngested.toInstant().toString());
                    payload.put("content_available_at", article.providerAvailableAt().toString());
                    payload.put("content_ingested_at", firstIngested.toInstant().toString());
                    payload.put("license_status", article.licenseStatus().name());
                    payload.put("match_quality", article.matchQuality().name());
                    payload.put("supersedes_content_revision_id", null);
                    final String json;
                    try { json = mapper.writeValueAsString(payload); }
                    catch (JsonProcessingException error) { return Mono.error(error); }
                    return database.sql("SELECT append_research_news_content_revision(CAST(:payload AS jsonb))")
                            .bind("payload", json).fetch().first()
                            .then(database.sql("""
                                INSERT INTO research_news_content_links(article_id,content_revision_id,attested_at)
                                VALUES (:article,:content,GREATEST(clock_timestamp(),:firstIngested))
                                ON CONFLICT DO NOTHING
                                """).bind("article", article.articleId()).bind("content", revisionId)
                                    .bind("firstIngested", firstIngested)
                                    .fetch().rowsUpdated()).then();
                });
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static <T> DatabaseClient.GenericExecuteSpec nullable(DatabaseClient.GenericExecuteSpec sql,
            String key, T value, Class<T> type) {
        return value == null ? sql.bindNull(key, type) : sql.bind(key, value);
    }
    private static OffsetDateTime offset(java.time.Instant time) { return time.atOffset(ZoneOffset.UTC); }
}
