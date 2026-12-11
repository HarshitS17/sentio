package com.sentio.scraper;

import com.rometools.rome.feed.synd.SyndEntry;
import com.rometools.rome.feed.synd.SyndFeed;
import com.rometools.rome.io.FeedException;
import com.rometools.rome.io.SyndFeedInput;
import com.rometools.rome.io.XmlReader;
import com.sentio.config.AppProperties;
import com.sentio.config.KafkaProducerService;
import com.sentio.model.NewsArticle;
import com.sentio.model.ArticleIdentity;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.core.Disposable;
import reactor.util.retry.Retry;

import java.io.IOException;
import java.net.URL;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Polls Yahoo Finance RSS feeds on a fixed interval and publishes each new
 * headline to the Kafka "raw-news" topic as a NewsArticle JSON message.
 *
 * ── HOW IT WORKS ──────────────────────────────────────────────────────────
 * 1. On startup (@PostConstruct), we start a Flux.interval timer.
 * 2. Every tick, we iterate over all configured RSS feed URLs.
 * 3. For each URL, we call Rome's SyndFeedInput to parse the XML.
 * 4. We map each RSS entry → NewsArticle and publish it to Kafka.
 * 5. Duplicate articles are suppressed via stable IDs in-process; PostgreSQL
 *    provides the durable uniqueness guarantee after restarts.
 *
 * ── WHY BLOCKING I/O ON A SEPARATE SCHEDULER ─────────────────────────────
 * Rome's SyndFeedInput.build(new XmlReader(url)) is a blocking HTTP call.
 * In a reactive app you must NEVER block on the main reactor thread.
 * We wrap each feed fetch in Mono.fromCallable(...).subscribeOn(Schedulers.boundedElastic())
 * which moves the blocking work onto a separate thread pool designed for this.
 *
 * ── WHY CONCURRENTHASHMAP FOR DEDUP ──────────────────────────────────────
 * RSS feeds re-serve old articles on every poll. Without dedup, Kafka would
 * receive the same headline 100+ times per hour. We store seen source URLs
 * and skip any article we've already published. ConcurrentHashMap.newKeySet()
 * is thread-safe without locks — important since multiple feeds scrape in parallel.
 * The in-memory set is only an optimization. Database uniqueness is authoritative.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RssScraper {

    private final AppProperties appProperties;
    private final KafkaProducerService kafkaProducerService;

    // Tracks URLs of articles we've already sent to Kafka — prevents re-publishing.
    private final Set<String> seenArticleIds = ConcurrentHashMap.newKeySet();
    private final Set<String> publishingArticleIds = ConcurrentHashMap.newKeySet();

    // Holds the interval subscription so it can be disposed on clean shutdown.
    private Disposable scrapeSubscription;

    /**
     * Starts the scraping loop when the Spring context is ready.
     * Runs immediately on startup (delay = 0), then repeats every scrapeIntervalSeconds.
     */
    @PostConstruct
    public synchronized void start() {
        if (!appProperties.isExternalPollingEnabled()) {
            log.info("RSS external polling disabled pending source permission review");
            return;
        }
        if (scrapeSubscription != null && !scrapeSubscription.isDisposed()) return;
        int intervalSeconds = appProperties.getScrapeIntervalSeconds();
        log.info("RssScraper starting — polling {} feeds every {}s",
                appProperties.getRssFeedsByTicker().size(), intervalSeconds);

        scrapeSubscription = Flux.interval(Duration.ZERO, Duration.ofSeconds(intervalSeconds))
                .onBackpressureDrop()
                .concatMap(tick -> scrapeAllFeeds())
                .subscribe(
                        result -> {},               // each article is logged inside publishArticle()
                        error -> log.error("RssScraper fatal error: {}", error.getMessage())
                );
    }

    /**
     * Stops the scraping loop on clean shutdown.
     */
    @PreDestroy
    public synchronized void stop() {
        if (scrapeSubscription != null) {
            scrapeSubscription.dispose();
            log.info("RssScraper stopped");
        }
    }

    /**
     * Iterates over all configured RSS feed URLs and scrapes each one.
     * Returns a Flux that emits one item per successfully published article.
     *
     * Flux.fromIterable turns the list of feed URLs into a reactive stream,
     * then flatMap fires all scrapes concurrently (up to default concurrency).
     */
    private Flux<Void> scrapeAllFeeds() {
        return Flux.fromIterable(appProperties.getRssFeedsByTicker().entrySet())
                .flatMap(feed -> scrapeFeed(feed.getValue(), feed.getKey()));
    }

    /**
     * Fetches and parses a single RSS feed URL, then publishes each new article to Kafka.
     *
     * @param feedUrl the Yahoo Finance RSS URL, e.g. "https://feeds.finance.yahoo.com/..."
     * @param ticker  the stock symbol this feed belongs to, e.g. "AAPL"
     * @return Flux<Void> — one item per successfully published article
     */
    private Flux<Void> scrapeFeed(String feedUrl, String ticker) {
        return Mono.fromCallable(() -> parseFeed(feedUrl))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMapMany(feed -> Flux.fromIterable(feed.entries())
                .filter(entry -> hasUnseenArticle(entry, ticker))
                .flatMap(entry -> {
                    NewsArticle article = toNewsArticle(entry, ticker, feed.title());
                    return publishArticle(article, ticker)
                            .doOnSuccess(ignored -> markSeen(article.getArticleId()))
                            .onErrorResume(e -> {
                                releaseForRetry(article.getArticleId());
                                log.warn("Failed to publish RSS article [{}]: {}", ticker, e.getMessage());
                                return Mono.empty();
                            });
                }))
                .onErrorResume(e -> {
                    log.warn("Failed to scrape RSS feed [{}]: {}", ticker, e.getMessage());
                    return Flux.empty();
                });
    }

    /**
     * Blocking call — parses the RSS XML using Rome's SyndFeedInput.
     * Must always run on Schedulers.boundedElastic(), never on the reactor thread.
     *
     * @return list of feed entries (articles), or empty list on parse error
     */
    private ParsedFeed parseFeed(String feedUrl) throws IOException, FeedException {
        SyndFeedInput input = new SyndFeedInput();
        SyndFeed feed = input.build(new XmlReader(new URL(feedUrl)));
        return new ParsedFeed(feed.getTitle(), feed.getEntries());
    }

    private boolean hasUnseenArticle(SyndEntry entry, String ticker) {
        if (entry.getTitle() == null || entry.getTitle().isBlank()) return false;
        String articleId = articleId(entry, ticker);
        return !seenArticleIds.contains(articleId) && publishingArticleIds.add(articleId);
    }

    private void markSeen(String articleId) {
        seenArticleIds.add(articleId);
        publishingArticleIds.remove(articleId);
    }

    private void releaseForRetry(String articleId) {
        publishingArticleIds.remove(articleId);
    }

    /**
     * Converts a Rome SyndEntry into our domain model NewsArticle.
     * Handles null fields defensively — RSS feeds are inconsistent.
     */
    private NewsArticle toNewsArticle(SyndEntry entry, String ticker, String sourceName) {
        Instant publishedAt = (entry.getPublishedDate() != null)
                ? entry.getPublishedDate().toInstant()
                : null;

        // Some feeds put the summary in description, others leave it null
        String description = (entry.getDescription() != null)
                ? entry.getDescription().getValue()
                : "";

        return NewsArticle.builder()
                .articleId(articleId(entry, ticker))
                .ticker(ticker)
                .title(entry.getTitle())
                .description(description)
                .sourceName(sourceName)
                .publishedAt(publishedAt)
                .ingestedAt(Instant.now())
                .sourceUrl(entry.getLink())
                .build();
    }

    private String articleId(SyndEntry entry, String ticker) {
        Instant publishedAt = entry.getPublishedDate() == null ? null : entry.getPublishedDate().toInstant();
        return ArticleIdentity.create(ticker, entry.getLink(), entry.getTitle(), publishedAt);
    }

    /**
     * Sends a NewsArticle to the Kafka "raw-news" topic.
     * The ticker is used as the Kafka message key — this ensures all articles
     * for the same stock go to the same Kafka partition (ordering guarantee).
     */
    private Mono<Void> publishArticle(NewsArticle article, String ticker) {
        log.info("[RssScraper] Publishing: ticker={} title=\"{}\"", ticker, article.getTitle());
        return Mono.defer(() -> kafkaProducerService.send("raw-news", ticker, article))
                .retryWhen(Retry.backoff(3, Duration.ofMillis(100)));
    }

    private record ParsedFeed(String title, List<SyndEntry> entries) {}
}
