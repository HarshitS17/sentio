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
import java.util.LinkedHashMap;
import java.util.Map;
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

    /** Legacy positional feed configuration, accepted for existing deployments only. */
    private List<String> rssFeeds;
    /** Feed URLs keyed by their canonical ticker. */
    private Map<String, String> rssFeedsByTicker;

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

    /** Existing external Yahoo polling stays off until automated-use rights are reviewed. */
    private boolean externalPollingEnabled = false;

    @PostConstruct
    void applyOverridesAndValidate() {
        if (externalPollingEnabled) {
            throw new IllegalStateException("External Yahoo polling cannot be enabled without reviewed collection rights");
        }
        if (tickers == null || tickers.stream().anyMatch(ticker -> ticker == null || ticker.isBlank())) {
            throw new IllegalStateException("app.tickers must not contain blank entries");
        }
        if (tickers.stream().anyMatch(ticker -> !TICKER_PATTERN.matcher(ticker.trim()).matches())) {
            throw new IllegalStateException("app.tickers contains an invalid ticker symbol");
        }
        tickers = tickers.stream().map(ticker -> ticker.trim().toUpperCase(Locale.ROOT)).toList();
        if (tickers.stream().distinct().count() != tickers.size()) {
            throw new IllegalStateException("app.tickers must not contain duplicate symbols");
        }
        if (rssFeedsOverride != null && !"__sentio_rss_feeds_unset__".equals(rssFeedsOverride)) {
            rssFeeds = Arrays.stream(rssFeedsOverride.split(",", -1)).map(String::trim).toList();
        }
        if (rssFeeds != null) {
            if (rssFeeds.size() != tickers.size()) {
                throw new IllegalStateException("Legacy app.rss-feeds must match app.tickers in length");
            }
            Map<String, String> legacy = new LinkedHashMap<>();
            for (int i = 0; i < tickers.size(); i++) legacy.put(tickers.get(i), rssFeeds.get(i));
            rssFeedsByTicker = legacy;
        }
        if (rssFeedsByTicker == null) rssFeedsByTicker = Map.of();
        Map<String, String> canonicalFeeds = new LinkedHashMap<>();
        rssFeedsByTicker.forEach((symbol, url) -> {
            if (symbol == null || !TICKER_PATTERN.matcher(symbol.trim()).matches()
                    || url == null || url.isBlank()) {
                throw new IllegalStateException("app.rss-feeds-by-ticker contains an invalid entry");
            }
            String canonical = symbol.trim().toUpperCase(Locale.ROOT);
            if (!tickers.contains(canonical) || canonicalFeeds.putIfAbsent(canonical, url.trim()) != null) {
                throw new IllegalStateException("app.rss-feeds-by-ticker contains an untracked or duplicate ticker");
            }
        });
        rssFeedsByTicker = Map.copyOf(canonicalFeeds);
    }
}
