package com.sentio.market;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GdeltArticleListFeedAdapterTest {
    private static GdeltArticleListFeedAdapter adapter(HttpStatus status, String body,
                                                        AtomicInteger calls, String retryAfter) {
        WebClient client = WebClient.builder().exchangeFunction(request -> {
            calls.incrementAndGet();
            assertThat(request.url().getPath()).isEqualTo("/gdeltv3/gal/feed.rss");
            var response = ClientResponse.create(status);
            if (retryAfter != null) response.header(HttpHeaders.RETRY_AFTER, retryAfter);
            return Mono.just(response.body(body).build());
        }).build();
        return new GdeltArticleListFeedAdapter(client, Duration.ofSeconds(5));
    }

    private static byte[] rss(String inner) {
        return ("<rss version='2.0'><channel><title>GDELT</title>" + inner
                + "</channel></rss>").getBytes(StandardCharsets.UTF_8);
    }

    @Test void validEntryUsesConservativeFeedClockAndNeverStoresBody() {
        var adapter = adapter(HttpStatus.OK, "", new AtomicInteger(), null);
        var batch = adapter.parse(rss("""
                <lastBuildDate>Thu, 26 Nov 2026 10:00:00 GMT</lastBuildDate>
                <item><title>Reliance Industries reports earnings</title>
                <link>https://publisher.example/story</link><description>BODY MUST NOT PERSIST</description></item>
                """), 10);
        assertThat(batch.feedEntries()).isEqualTo(1);
        assertThat(batch.issuerPrefiltered()).isEqualTo(1);
        var candidate = batch.candidates().get(0).candidate();
        assertThat(candidate.seen()).isEqualTo(Instant.parse("2026-11-26T10:00:00Z"));
        assertThat(candidate.rawSeen()).isEqualTo("2026-11-26T10:00:00Z");
        assertThat(candidate.title()).doesNotContain("BODY MUST NOT PERSIST");
        assertThat(candidate.sourceUrl()).isEqualTo("https://publisher.example/story");
    }

    @Test void noDateRemainsUnknownRatherThanInvented() {
        var batch = adapter(HttpStatus.OK, "", new AtomicInteger(), null).parse(rss("""
                <item><title>Reliance Industries reports earnings</title>
                <link>https://publisher.example/story</link></item>
                """), 10);
        assertThat(batch.candidates().get(0).candidate().seen()).isNull();
    }

    @Test void invalidDateAndUrlAreRejected() {
        var batch = adapter(HttpStatus.OK, "", new AtomicInteger(), null).parse(rss("""
                <item><title>Reliance Industries reports earnings</title><link>https://publisher.example/a</link>
                <pubDate>not a date</pubDate></item>
                <item><title>Reliance Industries reports earnings</title><link>file:///etc/passwd</link></item>
                """), 10);
        assertThat(batch.candidates()).allMatch(c -> "INVALID_FEED_METADATA".equals(c.rejection()));
    }

    @Test void duplicateUrlIsReportedAndCandidateLimitIsStrict() {
        var batch = adapter(HttpStatus.OK, "", new AtomicInteger(), null).parse(rss("""
                <item><title>Reliance Industries earnings</title><link>https://publisher.example/a</link></item>
                <item><title>Reliance Industries earnings</title><link>https://publisher.example/a</link></item>
                <item><title>Reliance Industries earnings</title><link>https://publisher.example/b</link></item>
                """), 2);
        assertThat(batch.feedEntries()).isEqualTo(3);
        assertThat(batch.issuerPrefiltered()).isEqualTo(3);
        assertThat(batch.candidates()).hasSize(2);
        assertThat(batch.candidates().get(1).rejection()).isEqualTo("DUPLICATE_URL");
    }

    @Test void malformedXmlAndXxeFailClosed() {
        var adapter = adapter(HttpStatus.OK, "", new AtomicInteger(), null);
        assertThatThrownBy(() -> adapter.parse("<rss><item>".getBytes(StandardCharsets.UTF_8), 10))
                .isInstanceOf(GdeltArticleListFeedAdapter.FeedFailure.class)
                .hasMessageContaining("MALFORMED_XML");
        assertThatThrownBy(() -> adapter.parse("""
                <!DOCTYPE rss [<!ENTITY secret SYSTEM "file:///etc/passwd">]>
                <rss><channel><item><title>&secret;</title></item></channel></rss>
                """.getBytes(StandardCharsets.UTF_8), 10))
                .isInstanceOf(GdeltArticleListFeedAdapter.FeedFailure.class)
                .hasMessageContaining("UNSAFE_XML");
    }

    @Test void oversizedResponseFailsBeforeParsing() {
        var adapter = adapter(HttpStatus.OK, "", new AtomicInteger(), null);
        assertThatThrownBy(() -> adapter.parse(new byte[4 * 1024 * 1024 + 1], 10))
                .isInstanceOf(GdeltArticleListFeedAdapter.FeedFailure.class)
                .hasMessageContaining("OVERSIZED_RESPONSE");
    }

    @Test void successfulProviderResponseIsParsed() {
        var calls = new AtomicInteger();
        var adapter = adapter(HttpStatus.OK, new String(rss("""
                <item><title>Reliance Industries announces results</title>
                <link>https://publisher.example/a</link></item>
                """), StandardCharsets.UTF_8), calls, null);
        assertThat(adapter.fetch(10).block().candidates()).hasSize(1);
        assertThat(calls).hasValue(1);
    }

    @Test void fullSnapshotCoverageIsSeparateFromTenCandidateLimit() {
        var adapter = adapter(HttpStatus.OK, "", new AtomicInteger(), null);
        StringBuilder xml = new StringBuilder("<rss><channel>");
        for (int i = 0; i < 11; i++) xml.append("<item><title>Infosys reports earnings</title>")
                .append("<link>https://publisher.example/").append(i).append("</link></item>");
        xml.append("<item><title>TCS exam dates released</title><link>https://publisher.example/tcs</link></item>")
                .append("<item><title>Unrelated headline</title><link>https://publisher.example/other</link></item>")
                .append("</channel></rss>");
        var batch = adapter.parse(xml.toString().getBytes(StandardCharsets.UTF_8), 10);
        assertThat(batch.feedEntries()).isEqualTo(13);
        assertThat(batch.candidates()).hasSize(10);
        assertThat(batch.coverage().titleMatchesByIssuer()).containsEntry("INFY", 11);
        assertThat(batch.coverage().ambiguous()).isEqualTo(1);
        assertThat(batch.coverage().unmatched()).isEqualTo(1);
    }

    @Test void rateLimitHonorsRetryAfterWithoutSecondRequest() {
        var calls = new AtomicInteger();
        var adapter = adapter(HttpStatus.TOO_MANY_REQUESTS, "limited", calls, "120");
        assertThatThrownBy(() -> adapter.fetch(10).block())
                .isInstanceOf(GdeltArticleListFeedAdapter.FeedFailure.class)
                .hasMessageContaining("RATE_LIMIT HTTP 429 Retry-After 120s");
        assertThat(calls).hasValue(1);
    }

    @Test void redirectsAreRejectedWithoutFollowing() {
        var calls = new AtomicInteger();
        assertThatThrownBy(() -> adapter(HttpStatus.FOUND, "", calls, null).fetch(10).block())
                .isInstanceOf(GdeltArticleListFeedAdapter.FeedFailure.class)
                .hasMessageContaining("UNEXPECTED_REDIRECT HTTP 302");
        assertThat(calls).hasValue(1);
    }

    @Test void timeoutClassificationIsDeterministic() {
        assertThat(GdeltArticleListFeedAdapter.classify(
                new io.netty.handler.ssl.SslHandshakeTimeoutException("slow")).kind())
                .isEqualTo(GdeltArticleListFeedAdapter.FailureKind.TLS_HANDSHAKE_TIMEOUT);
        assertThat(GdeltArticleListFeedAdapter.classify(
                new io.netty.channel.ConnectTimeoutException("slow")).kind())
                .isEqualTo(GdeltArticleListFeedAdapter.FailureKind.CONNECTION_TIMEOUT);
    }
}
