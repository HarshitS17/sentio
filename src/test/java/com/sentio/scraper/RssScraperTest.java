package com.sentio.scraper;

import com.sentio.config.AppProperties;
import com.sentio.config.KafkaProducerService;
import com.sentio.model.NewsArticle;
import com.rometools.rome.feed.synd.SyndEntry;
import com.sentio.model.ArticleIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Tests for RssScraper retry behavior and lifecycle.
 * Verifies that retryWhen retry attempts actually recreate the operation
 * via Mono.defer(), and that permanent failures are handled correctly.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RssScraperTest {

    @Mock
    private AppProperties appProperties;

    @Mock
    private KafkaProducerService kafkaProducerService;

    private RssScraper scraper;

    @BeforeEach
    void setUp() {
        scraper = new RssScraper(appProperties, kafkaProducerService);
        when(appProperties.getRssFeedsByTicker()).thenReturn(java.util.Map.of("AAPL", "not-a-valid-url"));
        when(appProperties.getTickers()).thenReturn(List.of("AAPL"));
        when(appProperties.getScrapeIntervalSeconds()).thenReturn(60);
    }

    /**
     * Verifies that transient Kafka failure triggers retries,
     * and the pipeline does not crash.
     * retryWhen re-subscribes to the same Mono structure.
     */
    @Test
    void publishArticle_transientFailureRetriesAndRecovers() throws Exception {
        NewsArticle article = NewsArticle.builder()
                .title("Apple beats earnings")
                .description("Strong quarterly results")
                .sourceUrl("http://example.com/article")
                .build();

        when(kafkaProducerService.send(any(), any(), any()))
                .thenReturn(Mono.error(new RuntimeException("transient error")), Mono.empty());

        Mono<Void> result = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                scraper, "publishArticle", article, "AAPL");

        result.block(Duration.ofMinutes(1));
        verify(kafkaProducerService, times(2)).send(any(), any(), any());
    }

    /**
     * Verifies that publishArticle propagates retry exhaustion so scrapeFeed
     * can release the URL and retry it on a later feed poll.
     */
    @Test
    void publishArticle_permanentFailurePropagatesAfterRetries() throws Exception {
        NewsArticle article = NewsArticle.builder()
                .title("Test headline")
                .build();

        when(kafkaProducerService.send(any(), any(), any()))
                .thenReturn(Mono.error(new RuntimeException("permanent failure")));

        Mono<Void> result = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                scraper, "publishArticle", article, "AAPL");

        // Exhaustion remains an error so scrapeFeed can release the URL for a later poll.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> result.block(Duration.ofMinutes(1)))
                .isInstanceOf(RuntimeException.class);

        // send was called at least once (retryWhen re-subscribes)
        verify(kafkaProducerService, times(4)).send(any(), any(), any());
    }

    /**
     * Verifies that scrapeFeed parse failure returns empty without throwing.
     */
    @Test
    void scrapeFeed_parseFailure_returnsEmptyDoesNotThrow() throws Exception {
        when(appProperties.getRssFeedsByTicker()).thenReturn(java.util.Map.of("AAPL", "not-a-valid-url"));
        when(appProperties.getTickers()).thenReturn(List.of("BAD"));

        // scrapeFeed returns Flux<Void>, not Mono<Void>
        Object result = ReflectionTestUtils.invokeMethod(
                scraper, "scrapeFeed", "not-a-valid-url", "BAD");

        assertThat(((reactor.core.publisher.Flux<?>) result).blockLast(Duration.ofSeconds(10))).isNull();
    }

    @Test
    void convertsFeedArticleWithoutPublicationTimeWithoutFabricatingTimestamp() {
        SyndEntry entry = mock(SyndEntry.class);
        when(entry.getTitle()).thenReturn("A headline without a publication date");
        when(entry.getLink()).thenReturn("https://example.test/headline");
        when(entry.getPublishedDate()).thenReturn(null);
        when(entry.getDescription()).thenReturn(null);

        NewsArticle article = (NewsArticle) ReflectionTestUtils.invokeMethod(
                scraper, "toNewsArticle", entry, "AAPL", "Yahoo Finance");

        assertThat(article.getPublishedAt()).isNull();
        assertThat(article.getSourceUrl()).isEqualTo("https://example.test/headline");
        assertThat(article.getSourceName()).isEqualTo("Yahoo Finance");
        assertThat(article.getTicker()).isEqualTo("AAPL");
        assertThat(article.getArticleId()).isEqualTo(ArticleIdentity.create(
                "AAPL", "https://example.test/headline", "A headline without a publication date", null));
        assertThat(article.getIngestedAt()).isNotNull();
    }

    /**
     * Verifies lifecycle: @PostConstruct start() and @PreDestroy stop().
     */
    @Test
    void startAndStop_lifecycleDoesNotThrow() throws Exception {
        when(kafkaProducerService.send(any(), any(), any())).thenReturn(Mono.empty());

        // Invoke @PostConstruct start() via reflection
        java.lang.reflect.Method start = RssScraper.class.getDeclaredMethod("start");
        start.setAccessible(true);
        start.invoke(scraper);

        // Wait briefly for the interval to fire once
        Thread.sleep(300);

        // Invoke @PreDestroy stop()
        java.lang.reflect.Method stop = RssScraper.class.getDeclaredMethod("stop");
        stop.setAccessible(true);
        stop.invoke(scraper);
    }
}
