package com.sentio.service;

import com.sentio.model.NewsArticleResponse;
import com.sentio.model.NewsPage;
import com.sentio.model.SentimentLabel;
import com.sentio.repository.NewsArticleStore;
import com.sentio.repository.NewsSearch;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class NewsQueryService {
    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    private final NewsArticleStore store;
    private final TickerCatalogService tickerCatalogService;

    public Mono<NewsPage> search(String ticker, String sentiment, String q,
                                 String from, String to, Integer requestedLimit, String cursor) {
        String canonicalTicker = ticker == null || ticker.isBlank()
                ? null : tickerCatalogService.requireCanonical(ticker);
        SentimentLabel label = parseSentiment(sentiment);
        Instant fromTime = parseInstant(from, "INVALID_FROM");
        Instant toTime = parseInstant(to, "INVALID_TO");
        if (fromTime != null && toTime != null && fromTime.isAfter(toTime)) {
            throw new NewsQueryException("INVALID_TIME_RANGE", "from must be earlier than or equal to to.");
        }
        String query = q == null || q.isBlank() ? null : q.trim();
        if (query != null && query.length() > 200) {
            throw new NewsQueryException("QUERY_TOO_LONG", "q must be at most 200 characters.");
        }
        int limit = requestedLimit == null ? DEFAULT_LIMIT : requestedLimit;
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new NewsQueryException("INVALID_LIMIT", "limit must be between 1 and 100.");
        }
        CursorPosition position = decodeCursor(cursor);
        NewsSearch search = new NewsSearch(canonicalTicker, label, query, fromTime, toTime,
                limit + 1, position == null ? null : position.sortTime(),
                position == null ? null : position.articleId());

        return store.search(search).collectList().map(items -> {
            boolean hasMore = items.size() > limit;
            List<NewsArticleResponse> pageItems = hasMore ? items.subList(0, limit) : items;
            String next = hasMore && !pageItems.isEmpty() ? encodeCursor(pageItems.get(pageItems.size() - 1)) : null;
            return new NewsPage(List.copyOf(pageItems), next);
        });
    }

    private SentimentLabel parseSentiment(String sentiment) {
        if (sentiment == null || sentiment.isBlank()) return null;
        try {
            return SentimentLabel.valueOf(sentiment.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            throw new NewsQueryException("INVALID_SENTIMENT", "sentiment must be POSITIVE, NEGATIVE, or NEUTRAL.");
        }
    }

    private Instant parseInstant(String value, String code) {
        if (value == null || value.isBlank()) return null;
        try {
            return Instant.parse(value.trim());
        } catch (DateTimeParseException error) {
            throw new NewsQueryException(code, "Time filters must be ISO-8601 instants, for example 2026-11-04T10:00:00Z.");
        }
    }

    private CursorPosition decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) return null;
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = decoded.split("\\n", 2);
            if (parts.length != 2 || parts[1].isBlank()) throw new IllegalArgumentException();
            Instant sortTime = Instant.parse(parts[0]);
            if (!parts[1].matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
            return new CursorPosition(sortTime, parts[1]);
        } catch (RuntimeException error) {
            throw new NewsQueryException("INVALID_CURSOR", "cursor is invalid.");
        }
    }

    private String encodeCursor(NewsArticleResponse item) {
        Instant sortTime = item.publishedAt() == null ? item.ingestedAt() : item.publishedAt();
        String value = sortTime + "\n" + item.articleId();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private record CursorPosition(Instant sortTime, String articleId) {}
}
