package com.sentio.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GdeltProspectiveMetadataAdapterTest {
    private static final String VALID = """
            {"articles":[{"title":"Reliance Industries reports earnings",
              "url":"https://publisher.example/story", "domain":"publisher.example",
              "seendate":"20261126T100000Z", "language":"English", "body":"DO NOT STORE"}]}
            """;

    @Test
    void validMetadataHasStableIdentityAndNeverIncludesPublisherBody() {
        var adapter = new GdeltProspectiveMetadataAdapter(WebClient.builder().build(), new ObjectMapper());
        var first = adapter.parse(VALID, 1).get(0).candidate();
        var replay = adapter.parse(VALID, 1).get(0).candidate();
        assertThat(first.recordId()).isEqualTo(replay.recordId()).hasSize(64);
        assertThat(first.checksum()).isEqualTo(replay.checksum()).hasSize(64);
        assertThat(first.seen()).isEqualTo(Instant.parse("2026-11-26T10:00:00Z"));
        assertThat(first.toString()).doesNotContain("DO NOT STORE");
    }

    @Test
    void malformedResponseAndInvalidTimestampAreRejected() {
        var adapter = new GdeltProspectiveMetadataAdapter(WebClient.builder().build(), new ObjectMapper());
        assertThatThrownBy(() -> adapter.parse("not-json", 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> adapter.parse("{}", 1)).isInstanceOf(IllegalArgumentException.class);
        assertThat(adapter.parse(VALID.replace("20261126T100000Z", "not-a-time"), 1).get(0).rejection())
                .isEqualTo("INVALID_GDELT_METADATA");
        assertThatThrownBy(() -> adapter.parse(VALID.replace("}]}", "},{},{}]}"), 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void providerRateLimitRetriesOnlyWithinBound() {
        var attempts = new AtomicInteger();
        WebClient client = WebClient.builder().baseUrl("https://api.gdeltproject.org")
                .exchangeFunction(request -> {
                    attempts.incrementAndGet();
                    return Mono.just(ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                            .header("Retry-After", "120").body("rate limited").build());
                }).build();
        var adapter = new GdeltProspectiveMetadataAdapter(client, new ObjectMapper(),
                Duration.ofMillis(1));
        assertThatThrownBy(() -> adapter.fetch(Instant.parse("2026-11-25T00:00:00Z"),
                Instant.parse("2026-11-26T00:00:00Z"), 1).block())
                .isInstanceOf(GdeltProspectiveMetadataAdapter.AccessFailure.class)
                .satisfies(error -> {
                    var rate = (GdeltProspectiveMetadataAdapter.AccessFailure) error;
                    assertThat(rate.kind()).isEqualTo(GdeltProspectiveMetadataAdapter.Kind.RATE_LIMIT);
                    assertThat(rate.httpStatus()).isEqualTo(429);
                    assertThat(rate.retryAfter()).isEqualTo(Duration.ofSeconds(120));
                });
        assertThat(attempts.get()).isEqualTo(1);
        assertThatThrownBy(() -> adapter.fetch(Instant.parse("2026-11-20T00:00:00Z"),
                Instant.parse("2026-11-26T00:00:00Z"), 11).block())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void classifiesConnectTlsAndOverallTimeoutsWithoutRequestDetails() {
        assertThat(GdeltProspectiveMetadataAdapter.classify(
                new io.netty.handler.ssl.SslHandshakeTimeoutException("handshake timed out")).kind())
                .isEqualTo(GdeltProspectiveMetadataAdapter.Kind.TLS_HANDSHAKE_TIMEOUT);
        assertThat(GdeltProspectiveMetadataAdapter.classify(
                new io.netty.channel.ConnectTimeoutException("connect timed out")).kind())
                .isEqualTo(GdeltProspectiveMetadataAdapter.Kind.CONNECTION_TIMEOUT);
        assertThat(GdeltProspectiveMetadataAdapter.classify(
                new java.util.concurrent.TimeoutException("deadline")).kind())
                .isEqualTo(GdeltProspectiveMetadataAdapter.Kind.OVERALL_DEADLINE);
        assertThat(GdeltProspectiveMetadataAdapter.retryAfter("Wed, 21 Oct 2037 07:28:00 GMT"))
                .isGreaterThan(Duration.ZERO);
    }

    @Test
    void successfulProviderResponseParsesWithoutPublisherBody() {
        WebClient client = WebClient.builder().baseUrl("https://api.gdeltproject.org")
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .body(VALID).build())).build();
        var adapter = new GdeltProspectiveMetadataAdapter(client, new ObjectMapper(),
                Duration.ofMillis(1));
        var rows = adapter.fetch(Instant.parse("2026-11-25T00:00:00Z"),
                Instant.parse("2026-11-26T12:00:00Z"), 1).block();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).candidate().title()).isEqualTo("Reliance Industries reports earnings");
        assertThat(rows.get(0).candidate().toString()).doesNotContain("DO NOT STORE");
    }

    @Test
    void serverOutageRetriesWithinSameBound() {
        var attempts = new AtomicInteger();
        WebClient client = WebClient.builder().baseUrl("https://api.gdeltproject.org")
                .exchangeFunction(request -> {
                    attempts.incrementAndGet();
                    return Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE)
                            .body("temporary outage").build());
                }).build();
        var adapter = new GdeltProspectiveMetadataAdapter(client, new ObjectMapper(),
                Duration.ofMillis(1));
        assertThatThrownBy(() -> adapter.fetch(Instant.parse("2026-11-25T00:00:00Z"),
                Instant.parse("2026-11-26T00:00:00Z"), 1).block())
                .isInstanceOf(RuntimeException.class);
        assertThat(attempts.get()).isEqualTo(3);
    }
}
