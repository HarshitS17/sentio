package com.sentio.config;

import lombok.Getter;
import lombok.Setter;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Binds everything under "app:" in application.yaml into a single typed object.
 *
 * Why do this instead of @Value("${app.tickers}")?
 * - @Value works for a single string, but breaks on lists and is harder to test.
 * - @ConfigurationProperties gives you a real Java object you can inject anywhere,
 *   and Spring validates it at startup — if a field is missing, the app won't start.
 *
 * Usage: inject AppProperties wherever you need tickers, feed URLs, or intervals.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app")
public class AppProperties {
    private static final Pattern TICKER_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9.-]{0,9}$");

    /**
     * Explicit deployment override. Kept separate from the app.* binding because
     * the documented public variable is APP_RSS_FEEDS (with both words separated).
     */
    @Value("${APP_RSS_FEEDS:__sentio_rss_feeds_unset__}")
    private String rssFeedsOverride;

    /**
     * List of ticker symbols to track, e.g. ["AAPL", "TSLA", "NVDA", "MSFT"].
     * Comes from app.tickers in application.yaml.
     */
    private List<String> tickers;

    /**
     * Yahoo Finance RSS feed URLs, one per ticker.
     * Order must match tickers — index 0 = AAPL feed, index 1 = TSLA feed, etc.
     * Comes from app.rss-feeds in application.yaml.
     */
    private List<String> rssFeeds;

    /**
     * How often the RSS scraper should poll, in seconds. Default: 30.
     * Comes from app.scrape-interval-seconds in application.yaml.
     */
    private int scrapeIntervalSeconds = 30;

    /**
     * How often the price poller should fetch stock prices, in seconds. Default: 60.
     * Comes from app.price-poll-interval-seconds in application.yaml.
     */
    private int pricePollIntervalSeconds = 60;

    @PostConstruct
    void applyOverridesAndValidate() {
        if (!"__sentio_rss_feeds_unset__".equals(rssFeedsOverride)) {
            rssFeeds = Arrays.stream(rssFeedsOverride.split(",", -1))
                    .map(String::trim)
                    .toList();
        }

        if (tickers == null || rssFeeds == null || tickers.size() != rssFeeds.size()) {
            throw new IllegalStateException("app.tickers and app.rss-feeds must contain the same number of entries");
        }
        if (tickers.stream().anyMatch(ticker -> ticker == null || ticker.isBlank())
                || rssFeeds.stream().anyMatch(feed -> feed == null || feed.isBlank())) {
            throw new IllegalStateException("app.tickers and app.rss-feeds must not contain blank entries");
        }
        if (tickers.stream().anyMatch(ticker -> !TICKER_PATTERN.matcher(ticker.trim()).matches())) {
            throw new IllegalStateException("app.tickers contains an invalid ticker symbol");
        }
        tickers = tickers.stream().map(ticker -> ticker.trim().toUpperCase(Locale.ROOT)).toList();
        if (tickers.stream().distinct().count() != tickers.size()) {
            throw new IllegalStateException("app.tickers must not contain duplicate symbols");
        }
    }
}
