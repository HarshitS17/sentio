package com.sentio.service;

import com.sentio.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TickerCatalogServiceTest {
    private TickerCatalogService service;

    @BeforeEach
    void setUp() {
        AppProperties properties = mock(AppProperties.class);
        when(properties.getTickers()).thenReturn(List.of("AAPL", "TSLA", "NVDA", "MSFT"));
        service = new TickerCatalogService(properties);
    }

    @Test
    void returnsOnlyConfiguredSymbolsWithoutInventingMetadata() {
        assertThat(service.list())
                .extracting("symbol")
                .containsExactly("AAPL", "TSLA", "NVDA", "MSFT");
        assertThat(service.list()).allSatisfy(item -> assertThat(item.trackingStatus()).isEqualTo("TRACKED"));
    }

    @Test
    void canonicalizesCaseAndWhitespace() {
        assertThat(service.requireCanonical(" aapl ")).isEqualTo("AAPL");
    }

    @Test
    void rejectsValidButUntrackedSymbol() {
        assertThatThrownBy(() -> service.requireCanonical("GOOGL"))
                .isInstanceOfSatisfying(TickerApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo("TICKER_UNTRACKED");
                    assertThat(exception.getStatus().value()).isEqualTo(404);
                });
    }

    @Test
    void rejectsMalformedSymbol() {
        for (String symbol : List.of("", "123", "AAPL/TSLA", "AAPL?x=1", "TOO-LONG-TICKER")) {
            assertThatThrownBy(() -> service.requireCanonical(symbol))
                    .as("symbol %s", symbol)
                    .isInstanceOfSatisfying(TickerApiException.class, exception -> {
                        assertThat(exception.getCode()).isEqualTo("INVALID_TICKER");
                        assertThat(exception.getStatus().value()).isEqualTo(400);
                    });
        }
    }
}
