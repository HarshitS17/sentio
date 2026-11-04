package com.sentio.controller;

import com.sentio.config.AppProperties;
import com.sentio.service.TickerCatalogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TickerControllerTest {
    private WebTestClient client;

    @BeforeEach
    void setUp() {
        AppProperties properties = mock(AppProperties.class);
        when(properties.getTickers()).thenReturn(List.of("AAPL", "TSLA", "NVDA", "MSFT"));
        TickerCatalogService service = new TickerCatalogService(properties);
        client = WebTestClient.bindToController(new TickerController(service))
                .controllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void listsConfiguredTickers() {
        client.get().uri("/api/tickers").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$[0].symbol").isEqualTo("AAPL")
                .jsonPath("$[0].trackingStatus").isEqualTo("TRACKED")
                .jsonPath("$[0].name").doesNotExist()
                .jsonPath("$[1].symbol").isEqualTo("TSLA");
    }
}
