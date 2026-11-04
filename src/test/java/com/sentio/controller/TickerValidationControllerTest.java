package com.sentio.controller;

import com.sentio.config.AppProperties;
import com.sentio.scraper.PriceStore;
import com.sentio.service.TickerCatalogService;
import com.sentio.stream.SentimentStreamService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;
import static reactor.core.publisher.Mono.empty;

class TickerValidationControllerTest {
    private WebTestClient client;

    @BeforeEach
    void setUp() {
        AppProperties properties = mock(AppProperties.class);
        when(properties.getTickers()).thenReturn(List.of("AAPL", "TSLA", "NVDA", "MSFT"));
        TickerCatalogService catalog = new TickerCatalogService(properties);
        PriceStore priceStore = mock(PriceStore.class);
        when(priceStore.get(anyString())).thenReturn(empty());
        SentimentStreamService streamService = mock(SentimentStreamService.class);
        when(streamService.snapshot(anyString())).thenReturn(empty());

        client = WebTestClient.bindToController(
                        new PriceController(priceStore, streamService, catalog),
                        new SentimentStreamController(streamService, properties, catalog))
                .controllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void validUntrackedSymbolIsNotFoundAcrossDataRoutes() {
        client.get().uri("/api/price/GOOGL").exchange()
                .expectStatus().isNotFound().expectBody()
                .jsonPath("$.code").isEqualTo("TICKER_UNTRACKED");
        client.get().uri("/api/sentiment/snapshot/GOOGL").exchange()
                .expectStatus().isNotFound().expectBody()
                .jsonPath("$.code").isEqualTo("TICKER_UNTRACKED");
        client.get().uri("/api/sentiment/stream/GOOGL").exchange()
                .expectStatus().isNotFound().expectBody()
                .jsonPath("$.code").isEqualTo("TICKER_UNTRACKED");
    }

    @Test
    void malformedSymbolIsBadRequest() {
        client.get().uri("/api/price/AAPL%2FTSLA").exchange()
                .expectStatus().isBadRequest().expectBody()
                .jsonPath("$.code").isEqualTo("INVALID_TICKER");
    }

    @Test
    void trackedSymbolWithoutCachedPriceHasExplicitUnavailableCode() {
        client.get().uri("/api/price/aapl").exchange()
                .expectStatus().isNotFound().expectBody()
                .jsonPath("$.code").isEqualTo("DATA_UNAVAILABLE");
    }

    @Test
    void fullSnapshotKeepsExistingFieldsAndAddsAvailabilityStates() {
        client.get().uri("/api/price/full/aapl").exchange()
                .expectStatus().isOk().expectBody()
                .jsonPath("$.ticker").isEqualTo("AAPL")
                .jsonPath("$.price").isEmpty()
                .jsonPath("$.sentiment").isEmpty()
                .jsonPath("$.priceStatus").isEqualTo("UNAVAILABLE")
                .jsonPath("$.sentimentStatus").isEqualTo("UNAVAILABLE");
    }

    @Test
    void trackedSymbolWithoutSnapshotHasExplicitUnavailableCode() {
        client.get().uri("/api/sentiment/snapshot/AAPL").exchange()
                .expectStatus().isNotFound().expectBody()
                .jsonPath("$.code").isEqualTo("DATA_UNAVAILABLE");
    }
}
