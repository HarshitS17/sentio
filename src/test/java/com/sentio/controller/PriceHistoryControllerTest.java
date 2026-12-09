package com.sentio.controller;

import com.sentio.model.PriceHistoryItem;
import com.sentio.repository.PriceHistoryStore;
import com.sentio.service.TickerCatalogService;
import com.sentio.service.TickerApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class PriceHistoryControllerTest {
    private final PriceHistoryStore store = mock(PriceHistoryStore.class);
    private final TickerCatalogService catalog = mock(TickerCatalogService.class);
    private final PriceHistoryController controller = new PriceHistoryController(store, catalog);

    @Test
    void trackedTickerReturnsBoundedHistoryAndPassesDateRange() {
        Instant from = Instant.parse("2026-11-01T00:00:00Z");
        Instant to = Instant.parse("2026-11-02T00:00:00Z");
        PriceHistoryItem item = new PriceHistoryItem("id", "AAPL", 100, 1, 1,
                1000, from, to);
        when(catalog.requireCanonical("aapl")).thenReturn("AAPL");
        when(store.latest("AAPL", 10, from, to)).thenReturn(Flux.just(item));
        assertThat(controller.latest("aapl", 10, from, to).collectList().block()).containsExactly(item);
        verify(store).latest("AAPL", 10, from, to);
    }

    @Test
    void emptyHistoryIsEmptyRatherThanFabricated() {
        when(catalog.requireCanonical("AAPL")).thenReturn("AAPL");
        when(store.latest("AAPL", 100, null, null)).thenReturn(Flux.empty());
        assertThat(controller.latest("AAPL", 100, null, null).collectList().block()).isEmpty();
    }

    @Test
    void unknownTickerIsRejectedBeforeDatabaseQuery() {
        when(catalog.requireCanonical("GOOGL")).thenThrow(TickerApiException.untracked("GOOGL"));
        assertThatThrownBy(() -> controller.latest("GOOGL", 10, null, null))
                .isInstanceOf(TickerApiException.class)
                .satisfies(error -> assertThat(((TickerApiException) error).getCode())
                        .isEqualTo("TICKER_UNTRACKED"));
        verifyNoInteractions(store);
    }

    @Test
    void invalidLimitAndTimeRangeAreRejectedBeforeQuery() {
        when(catalog.requireCanonical("AAPL")).thenReturn("AAPL");
        assertThatThrownBy(() -> controller.latest("AAPL", 501, null, null))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> controller.latest("AAPL", 10,
                Instant.parse("2026-11-02T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z")))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(store);
    }

    @Test
    void databaseFailureIsNotConvertedToEmptyHistory() {
        when(catalog.requireCanonical("AAPL")).thenReturn("AAPL");
        when(store.latest("AAPL", 100, null, null))
                .thenReturn(Flux.error(new IllegalStateException("database unavailable")));
        assertThatThrownBy(() -> controller.latest("AAPL", 100, null, null).collectList().block())
                .isInstanceOf(IllegalStateException.class);
    }
}
