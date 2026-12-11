package com.sentio.repository;

import com.sentio.model.PriceTick;
import com.sentio.model.PriceHistoryItem;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;

/** Durable, replay-safe storage for Kafka price-tick events. */
@Repository
@RequiredArgsConstructor
public class PriceHistoryStore {
    private final DatabaseClient databaseClient;

    /** Identity hashes the exact payload, so distinct observations sharing a timestamp survive. */
    public Mono<Boolean> save(String ticker, String rawJson, PriceTick tick) {
        String eventId = eventId(ticker, rawJson);
        return databaseClient.sql("""
                INSERT INTO price_ticks (event_id, ticker, price, price_change, change_percent,
                    volume, observed_at, ingested_at)
                VALUES (:id, :ticker, :price, :change, :percent, :volume, :observedAt, :ingestedAt)
                ON CONFLICT (event_id) DO NOTHING
                """)
                .bind("id", eventId)
                .bind("ticker", ticker)
                .bind("price", tick.getRegularMarketPrice())
                .bind("change", tick.getRegularMarketChange())
                .bind("percent", tick.getRegularMarketChangePercent())
                .bind("volume", tick.getRegularMarketVolume())
                .bind("observedAt", tick.getFetchedAt().atOffset(ZoneOffset.UTC))
                .bind("ingestedAt", OffsetDateTime.ofInstant(Instant.now(), ZoneOffset.UTC))
                .fetch().rowsUpdated().map(rows -> rows > 0);
    }

    public static String eventId(String ticker, String rawJson) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((ticker + "\n" + rawJson).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    /** Bounded newest-first history; this is raw observed price, not adjusted daily close. */
    public Flux<PriceHistoryItem> latest(String ticker, int limit, Instant from, Instant to) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        StringBuilder sql = new StringBuilder("""
                SELECT event_id, ticker, price, price_change, change_percent, volume,
                       observed_at, ingested_at FROM price_ticks WHERE ticker = :ticker
                """);
        if (from != null) sql.append(" AND observed_at >= :fromTime");
        if (to != null) sql.append(" AND observed_at <= :toTime");
        sql.append(" ORDER BY observed_at DESC, event_id DESC LIMIT :limit");
        var statement = databaseClient.sql(sql.toString()).bind("ticker", ticker).bind("limit", limit);
        if (from != null) statement = statement.bind("fromTime", from.atOffset(ZoneOffset.UTC));
        if (to != null) statement = statement.bind("toTime", to.atOffset(ZoneOffset.UTC));
        return statement
                .map((row, metadata) -> new PriceHistoryItem(
                        row.get("event_id", String.class), row.get("ticker", String.class),
                        row.get("price", Double.class), row.get("price_change", Double.class),
                        row.get("change_percent", Double.class), row.get("volume", Long.class),
                        row.get("observed_at", OffsetDateTime.class).toInstant(),
                        row.get("ingested_at", OffsetDateTime.class).toInstant()))
                .all();
    }
}
