package com.sentio.repository;

import com.sentio.market.AdjustedDailyBar;
import com.sentio.market.MarketDataProvenance;
import com.sentio.market.NseExchangeCalendar;
import com.sentio.market.NseSecurityCatalog;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** Research bars are separate from raw Kafka ticks and require explicit adjustment evidence. */
@Repository
@RequiredArgsConstructor
public class AdjustedDailyBarStore {
    private final DatabaseClient database;
    private final NseExchangeCalendar calendar;
    private final NseSecurityCatalog catalog;

    public Mono<Boolean> upsert(AdjustedDailyBar bar) {
        boolean known = catalog.pilot().values().stream()
                .anyMatch(item -> item.canonicalKey().equals(bar.canonicalSecurityKey()));
        if (!known) throw new IllegalArgumentException("Unknown NSE pilot security");
        var session = calendar.status(bar.sessionDate());
        if (session != NseExchangeCalendar.SessionStatus.REGULAR
                && session != NseExchangeCalendar.SessionStatus.SPECIAL)
            throw new IllegalArgumentException("Unconfirmed or closed NSE session");
        if (bar.provenance().quality() == MarketDataProvenance.Quality.UNAVAILABLE)
            throw new IllegalArgumentException("Unavailable data cannot become a bar");
        var sql = database.sql("""
                INSERT INTO adjusted_daily_bars (
                    security_key, session_date, provider, open_price, high_price, low_price,
                    close_price, adjusted_close, volume, adjustment_method, adjustment_status,
                    source_url, observed_at, available_at, first_ingested_at, last_ingested_at, quality)
                VALUES (:security, :day, :provider, :open, :high, :low, :close, :adjusted,
                    :volume, :method, :status, :url, :observed, :available, :ingested, :ingested, :quality)
                ON CONFLICT (security_key, session_date, provider) DO UPDATE SET
                    open_price = EXCLUDED.open_price, high_price = EXCLUDED.high_price,
                    low_price = EXCLUDED.low_price, close_price = EXCLUDED.close_price,
                    adjusted_close = EXCLUDED.adjusted_close, volume = EXCLUDED.volume,
                    adjustment_method = EXCLUDED.adjustment_method,
                    adjustment_status = EXCLUDED.adjustment_status, source_url = EXCLUDED.source_url,
                    observed_at = EXCLUDED.observed_at, available_at = EXCLUDED.available_at,
                    last_ingested_at = EXCLUDED.last_ingested_at,
                    quality = EXCLUDED.quality
                WHERE EXCLUDED.available_at >= adjusted_daily_bars.available_at
                  AND (adjusted_daily_bars.adjusted_close IS NULL OR EXCLUDED.adjusted_close IS NOT NULL)
                """)
                .bind("security", bar.canonicalSecurityKey()).bind("day", bar.sessionDate())
                .bind("provider", bar.provenance().provider()).bind("open", bar.open())
                .bind("high", bar.high()).bind("low", bar.low()).bind("close", bar.close())
                .bind("volume", bar.volume()).bind("status", bar.adjustmentStatus().name())
                .bind("available", offset(bar.provenance().availableAt()))
                .bind("ingested", offset(bar.provenance().ingestedAt()))
                .bind("quality", bar.provenance().quality().name());
        sql = nullable(sql, "adjusted", bar.adjustedClose(), BigDecimal.class);
        sql = nullable(sql, "method", bar.adjustmentMethod(), String.class);
        sql = nullable(sql, "url", bar.provenance().sourceUrl(), String.class);
        sql = nullable(sql, "observed", bar.provenance().observedAt() == null
                ? null : offset(bar.provenance().observedAt()), OffsetDateTime.class);
        return sql.fetch().rowsUpdated().map(count -> count > 0);
    }

    public Flux<AdjustedDailyBar> history(String securityKey, LocalDate from, LocalDate to, int limit) {
        if (from == null || to == null || from.isAfter(to) || limit < 1 || limit > 1000)
            throw new IllegalArgumentException("Invalid or unbounded history request");
        return database.sql("""
                SELECT * FROM adjusted_daily_bars
                WHERE security_key = :security AND session_date BETWEEN :from AND :to
                ORDER BY session_date DESC, provider LIMIT :limit
                """)
                .bind("security", securityKey).bind("from", from).bind("to", to).bind("limit", limit)
                .map((row, meta) -> new AdjustedDailyBar(
                        row.get("security_key", String.class), row.get("session_date", LocalDate.class),
                        row.get("open_price", BigDecimal.class), row.get("high_price", BigDecimal.class),
                        row.get("low_price", BigDecimal.class), row.get("close_price", BigDecimal.class),
                        row.get("adjusted_close", BigDecimal.class), row.get("volume", Long.class),
                        row.get("adjustment_method", String.class),
                        AdjustedDailyBar.AdjustmentStatus.valueOf(row.get("adjustment_status", String.class)),
                        new MarketDataProvenance(row.get("provider", String.class), row.get("source_url", String.class),
                                instant(row.get("observed_at", OffsetDateTime.class)),
                                instant(row.get("available_at", OffsetDateTime.class)),
                                instant(row.get("last_ingested_at", OffsetDateTime.class)),
                                MarketDataProvenance.Quality.valueOf(row.get("quality", String.class)))))
                .all();
    }

    private static <T> DatabaseClient.GenericExecuteSpec nullable(DatabaseClient.GenericExecuteSpec sql,
            String name, T value, Class<T> type) {
        return value == null ? sql.bindNull(name, type) : sql.bind(name, value);
    }
    private static OffsetDateTime offset(java.time.Instant time) { return time.atOffset(ZoneOffset.UTC); }
    private static java.time.Instant instant(OffsetDateTime time) { return time == null ? null : time.toInstant(); }
}
