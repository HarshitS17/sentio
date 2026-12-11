package com.sentio.service;

import com.sentio.config.AppProperties;
import com.sentio.model.NewsArticleResponse;
import com.sentio.model.NewsPage;
import com.sentio.model.SentimentLabel;
import com.sentio.repository.NewsArticleStore;
import com.sentio.repository.NewsSearch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class NewsQueryServiceTest {
    private NewsArticleStore store;
    private NewsQueryService service;

    @BeforeEach
    void setUp() {
        store = mock(NewsArticleStore.class);
        AppProperties properties = mock(AppProperties.class);
        when(properties.getTickers()).thenReturn(List.of("AAPL", "TSLA", "NVDA", "MSFT"));
        service = new NewsQueryService(store, new TickerCatalogService(properties));
    }

    @Test
    void appliesFiltersAndReturnsStableNextCursor() {
        Instant published = Instant.parse("2026-11-04T10:00:00Z");
        when(store.search(any())).thenReturn(Flux.just(
                item("d", published), item("c", published), item("b", published)));

        NewsPage page = service.search("aapl", "positive", " earnings ",
                "2026-11-04T00:00:00Z", "2026-11-04T23:59:59Z", 2, null).block();

        assertThat(page.items()).extracting(NewsArticleResponse::articleId).containsExactly("d".repeat(64), "c".repeat(64));
        assertThat(page.nextCursor()).isNotBlank();
        ArgumentCaptor<NewsSearch> captor = ArgumentCaptor.forClass(NewsSearch.class);
        verify(store).search(captor.capture());
        assertThat(captor.getValue().ticker()).isEqualTo("AAPL");
        assertThat(captor.getValue().sentiment()).isEqualTo(SentimentLabel.POSITIVE);
        assertThat(captor.getValue().query()).isEqualTo("earnings");
        assertThat(captor.getValue().limit()).isEqualTo(3);
    }

    @Test
    void cursorContinuesAfterLastReturnedTuple() {
        Instant published = Instant.parse("2026-11-04T10:00:00Z");
        when(store.search(any())).thenReturn(Flux.just(item("c", published), item("b", published)))
                .thenReturn(Flux.empty());
        NewsPage first = service.search(null, null, null, null, null, 1, null).block();
        service.search(null, null, null, null, null, 1, first.nextCursor()).block();

        ArgumentCaptor<NewsSearch> captor = ArgumentCaptor.forClass(NewsSearch.class);
        verify(store, times(2)).search(captor.capture());
        assertThat(captor.getAllValues().get(1).cursorSortTime()).isEqualTo(published);
        assertThat(captor.getAllValues().get(1).cursorArticleId()).isEqualTo("c".repeat(64));
    }

    @Test
    void rejectsInvalidAndUntrackedTickerFilters() {
        assertThatThrownBy(() -> service.search("AAPL/TSLA", null, null, null, null, null, null))
                .isInstanceOfSatisfying(TickerApiException.class, error -> assertThat(error.getCode()).isEqualTo("INVALID_TICKER"));
        assertThatThrownBy(() -> service.search("GOOGL", null, null, null, null, null, null))
                .isInstanceOfSatisfying(TickerApiException.class, error -> assertThat(error.getCode()).isEqualTo("TICKER_UNTRACKED"));
        verifyNoInteractions(store);
    }

    @Test
    void validatesSentimentRangeAndCursor() {
        assertThatThrownBy(() -> service.search(null, "BULLISH", null, null, null, null, null))
                .isInstanceOfSatisfying(NewsQueryException.class, error -> assertThat(error.getCode()).isEqualTo("INVALID_SENTIMENT"));
        assertThatThrownBy(() -> service.search(null, null, null, null, null, 101, null))
                .isInstanceOfSatisfying(NewsQueryException.class, error -> assertThat(error.getCode()).isEqualTo("INVALID_LIMIT"));
        assertThatThrownBy(() -> service.search(null, null, null, "not-a-date", null, null, null))
                .isInstanceOfSatisfying(NewsQueryException.class, error -> assertThat(error.getCode()).isEqualTo("INVALID_FROM"));
        assertThatThrownBy(() -> service.search(null, null, null, null, null, null, "bad-cursor"))
                .isInstanceOfSatisfying(NewsQueryException.class, error -> assertThat(error.getCode()).isEqualTo("INVALID_CURSOR"));
        verifyNoInteractions(store);
    }

    private NewsArticleResponse item(String id, Instant published) {
        return new NewsArticleResponse(id.repeat(64), "AAPL", "Headline", null, null, null,
                published, published, 0.5f, SentimentLabel.POSITIVE, published, "VADER-Java/1.1.1");
    }
}
