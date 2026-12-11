package com.sentio.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import com.sentio.repository.HistoricalNewsStore;
import reactor.core.publisher.Mono;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;

class GdeltRelianceNewsAdapterTest {
    @Test
    void parsesBoundedMetadataWithoutInventingPublicationTime() {
        String fixture = """
                {"articles":[{"title":"Reliance Industries reports earnings",
                  "url":"https://publisher.example/reliance-earnings",
                  "domain":"publisher.example","seendate":"20261101T101500Z"}]}
                """;
        WebClient client = WebClient.builder().baseUrl("https://api.gdeltproject.org")
                .exchangeFunction(request -> {
                    assertThat(request.url().getQuery()).contains("maxrecords=50", "startdatetime=20261101000000");
                    return Mono.just(ClientResponse.create(HttpStatus.OK).body(fixture).build());
                }).build();
        var adapter = new GdeltRelianceNewsAdapter(client, new ObjectMapper());
        var rows = adapter.articles("NSE_EQ|INE002A01018", Instant.parse("2026-11-01T00:00:00Z"),
                Instant.parse("2026-11-02T00:00:00Z")).collectList().block();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).publishedAt()).isNull();
        assertThat(rows.get(0).publisher()).isEqualTo("publisher.example");
        assertThat(rows.get(0).provenance().availableAt()).isEqualTo(Instant.parse("2026-11-01T10:15:00Z"));
    }

    @Test
    void rejectsRateLimitTextAndUnboundedRequests() {
        WebClient client = WebClient.builder().baseUrl("https://api.gdeltproject.org")
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .body("Please limit requests to one every 5 seconds").build())).build();
        var adapter = new GdeltRelianceNewsAdapter(client, new ObjectMapper());
        Instant start = Instant.parse("2026-11-01T00:00:00Z");
        assertThatThrownBy(() -> adapter.articles("NSE_EQ|INE002A01018", start,
                start.plusSeconds(3600)).collectList().block()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> adapter.articles("NSE_EQ|INE002A01018", start,
                start.plusSeconds(8 * 86400)).collectList().block()).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void explicitBackfillPreservesProviderSeenTimeAndActualIngestionTime() {
        String fixture = """
                {"articles":[{"title":"Reliance Industries reports earnings",
                  "url":"https://publisher.example/reliance-earnings",
                  "domain":"publisher.example","seendate":"20261101T101500Z"}]}
                """;
        WebClient client = WebClient.builder().baseUrl("https://api.gdeltproject.org")
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK).body(fixture).build()))
                .build();
        HistoricalNewsStore store = mock(HistoricalNewsStore.class);
        when(store.saveIfAbsent(any())).thenReturn(Mono.just(true));
        when(store.saveIntelligence(any(), any(), any(), any(), any())).thenReturn(Mono.empty());
        when(store.ensureResearchContent(any())).thenReturn(Mono.empty());
        var importer = new GdeltRelianceBackfill(new GdeltRelianceNewsAdapter(client, new ObjectMapper()),
                new HistoricalNewsIngestion(store, new SecurityRelevance()));
        var result = importer.importRange(Instant.parse("2026-11-01T00:00:00Z"),
                Instant.parse("2026-11-02T00:00:00Z")).block();
        assertThat(result.insertedArticles()).isEqualTo(1);
        var capture = org.mockito.ArgumentCaptor.forClass(HistoricalNewsArticle.class);
        verify(store).saveIfAbsent(capture.capture());
        HistoricalNewsArticle saved = capture.getValue();
        assertThat(saved.observedLive()).isFalse();
        assertThat(saved.publishedAt()).isNull();
        assertThat(saved.providerAvailableAt()).isEqualTo(Instant.parse("2026-11-01T10:15:00Z"));
        assertThat(saved.firstIngestedAt()).isAfter(saved.providerAvailableAt());
        assertThat(saved.publisher()).isEqualTo("publisher.example");
    }
}
