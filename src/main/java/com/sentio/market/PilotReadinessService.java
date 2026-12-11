package com.sentio.market;

import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/** Reports stored facts; zero coverage remains NO_DATA rather than a readiness estimate. */
@Service
@RequiredArgsConstructor
public class PilotReadinessService {
    private final DatabaseClient database;
    private final NseSecurityCatalog catalog;
    private final NseExchangeCalendar calendar;

    public Flux<Readiness> report() {
        return Flux.fromIterable(catalog.pilot().values())
                .sort(java.util.Comparator.comparing(NseSecurityCatalog.NseSecurity::symbol))
                .concatMap(security -> one(security.symbol(), security.canonicalKey()));
    }

    private Mono<Readiness> one(String symbol, String security) {
        Mono<BarSummary> bars = database.sql("""
                SELECT count(*) AS total, count(DISTINCT session_date) AS unique_days,
                    min(session_date) AS first_day, max(session_date) AS last_day,
                    count(*) FILTER (WHERE adjustment_status='VERIFIED' AND adjusted_close IS NOT NULL) AS adjusted,
                    max(available_at) AS latest_available
                FROM adjusted_daily_bars WHERE security_key=:security
                """).bind("security", security).map((row, meta) -> new BarSummary(
                row.get("total", Long.class), row.get("unique_days", Long.class),
                row.get("first_day", LocalDate.class),
                row.get("last_day", LocalDate.class), row.get("adjusted", Long.class),
                row.get("latest_available", OffsetDateTime.class))).one();
        Mono<NewsSummary> news = database.sql("""
                SELECT count(*) FILTER (WHERE license_status='VERIFIED_FOR_RESEARCH'
                    AND match_quality='COMPANY_NAME') AS articles,
                    count(DISTINCT publisher) FILTER (WHERE license_status='VERIFIED_FOR_RESEARCH'
                    AND match_quality='COMPANY_NAME') AS publishers,
                    count(DISTINCT story_id) FILTER (WHERE license_status='VERIFIED_FOR_RESEARCH'
                    AND match_quality='COMPANY_NAME') AS stories,
                    count(*) FILTER (WHERE observed_live AND provider_available_at IS NOT NULL) AS live_with_availability
                FROM historical_news WHERE security_key=:security
                """).bind("security", security).map((row, meta) -> new NewsSummary(
                row.get("articles", Long.class), row.get("publishers", Long.class),
                row.get("stories", Long.class), row.get("live_with_availability", Long.class))).one();
        return Mono.zip(bars, news).map(pair -> {
            BarSummary b = pair.getT1(); NewsSummary n = pair.getT2();
            return new Readiness(symbol, security, b.firstDay(), b.lastDay(), b.total(), b.adjusted(),
                    missingSessions(b), n.articles(), n.publishers(), n.stories(), n.liveWithAvailability(),
                    b.latestAvailable() == null ? null : b.latestAvailable().toInstant(),
                    b.total() == 0 && n.articles() == 0 ? "NO_DATA" : "NOT_READY");
        });
    }

    private Integer missingSessions(BarSummary summary) {
        if (summary.firstDay() == null || summary.lastDay() == null
                || summary.firstDay().getYear() != 2026 || summary.lastDay().getYear() != 2026)
            return null;
        int expected = 0;
        for (LocalDate day = summary.firstDay(); !day.isAfter(summary.lastDay()); day = day.plusDays(1)) {
            var status = calendar.status(day);
            if (status == NseExchangeCalendar.SessionStatus.SPECIAL_PENDING) return null;
            if (status == NseExchangeCalendar.SessionStatus.REGULAR
                    || status == NseExchangeCalendar.SessionStatus.SPECIAL) expected++;
        }
        return Math.max(0, expected - Math.toIntExact(summary.uniqueDays()));
    }

    private record BarSummary(long total, long uniqueDays, LocalDate firstDay, LocalDate lastDay,
                              long adjusted, OffsetDateTime latestAvailable) {}
    private record NewsSummary(long articles, long publishers, long stories, long liveWithAvailability) {}
    public record Readiness(String symbol, String securityKey, LocalDate firstBar, LocalDate lastBar,
                            long barCount, long verifiedAdjustedBars, Integer missingSessions,
                            long attributableArticles, long independentPublishers, long uniqueStories,
                            long liveArticlesWithAvailability, java.time.Instant latestBarAvailableAt,
                            String status) {}
}
