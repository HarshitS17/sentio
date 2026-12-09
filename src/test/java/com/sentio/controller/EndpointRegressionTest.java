package com.sentio.controller;

import com.sentio.config.AppProperties;
import com.sentio.model.NewsPage;
import com.sentio.model.SentimentSnapshot;
import com.sentio.service.NewsQueryService;
import com.sentio.service.TickerCatalogService;
import com.sentio.stream.SentimentStreamService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EndpointRegressionTest {
    @Test
    void newsEndpointStillRoutesSearchParameters() {
        NewsQueryService query = mock(NewsQueryService.class);
        when(query.search(eq("AAPL"), isNull(), eq("growth"), isNull(), isNull(), eq(10), isNull()))
                .thenReturn(Mono.just(new NewsPage(List.of(), null)));
        WebTestClient.bindToController(new NewsController(query)).build().get()
                .uri("/api/news?ticker=AAPL&q=growth&limit=10").exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.items").isArray();
        verify(query).search(eq("AAPL"), isNull(), eq("growth"), isNull(), isNull(), eq(10), isNull());
    }

    @Test
    void sentimentSummaryAndSnapshotStillUseTrackedTicker() {
        AppProperties properties = new AppProperties();
        properties.setTickers(List.of("AAPL"));
        SentimentStreamService stream = mock(SentimentStreamService.class);
        SentimentSnapshot snapshot = SentimentSnapshot.builder().ticker("AAPL")
                .generatedAt(Instant.parse("2026-11-01T10:00:00Z")).build();
        when(stream.summary(List.of("AAPL"))).thenReturn(Flux.just(snapshot));
        when(stream.snapshot("AAPL")).thenReturn(Mono.just(snapshot));
        WebTestClient client = WebTestClient.bindToController(new SentimentStreamController(
                stream, properties, new TickerCatalogService(properties))).build();
        client.get().uri("/api/sentiment/summary").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$[0].ticker").isEqualTo("AAPL");
        client.get().uri("/api/sentiment/snapshot/aapl").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.ticker").isEqualTo("AAPL");
        verify(stream).snapshot("AAPL");
    }
}
