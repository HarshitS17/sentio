package com.sentio.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.market.NseExchangeCalendar;
import com.sentio.market.NseSecurityCatalog;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

import java.time.LocalDate;

/** Append-only research writes; no public controller exposes these records. */
@Repository
@RequiredArgsConstructor
public class ResearchRevisionStore {
    private final DatabaseClient database;
    private final NseExchangeCalendar calendar;
    private final NseSecurityCatalog catalog;
    private final ObjectMapper mapper = new ObjectMapper();

    public Mono<Boolean> appendBar(String json) {
        JsonNode node = parse(json);
        requirePilot(node.path("security_key").asText());
        var status = calendar.status(LocalDate.parse(node.path("session_date").asText()));
        if (status != NseExchangeCalendar.SessionStatus.REGULAR
                && status != NseExchangeCalendar.SessionStatus.SPECIAL)
            throw new IllegalArgumentException("Unconfirmed or closed NSE session");
        return append("append_research_bar_revision", json);
    }

    public Mono<Boolean> appendNewsContent(String json) {
        requirePilot(parse(json).path("security_key").asText());
        return append("append_research_news_content_revision", json);
    }

    public Mono<Boolean> appendSentiment(String json) {
        parse(json);
        return append("append_research_sentiment_revision", json);
    }

    private Mono<Boolean> append(String function, String json) {
        return database.sql("SELECT " + function + "(CAST(:payload AS jsonb)) AS inserted")
                .bind("payload", json)
                .map((row, metadata) -> Boolean.TRUE.equals(row.get("inserted", Boolean.class)))
                .one();
    }

    private JsonNode parse(String json) {
        try {
            if (json == null || json.isBlank()) throw new IllegalArgumentException("Revision payload required");
            JsonNode node = mapper.readTree(json);
            if (!node.isObject()) throw new IllegalArgumentException("Revision payload must be an object");
            return node;
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalArgumentException("Invalid revision JSON", error);
        }
    }

    private void requirePilot(String securityKey) {
        if (catalog.pilot().values().stream().noneMatch(item -> item.canonicalKey().equals(securityKey)))
            throw new IllegalArgumentException("Unknown NSE pilot security");
    }
}
