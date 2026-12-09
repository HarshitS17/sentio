package com.sentio.integration;

import com.sentio.config.AppProperties;
import com.sentio.controller.ApiExceptionHandler;
import com.sentio.controller.PriceHistoryController;
import com.sentio.model.PriceTick;
import com.sentio.repository.PriceHistoryStore;
import com.sentio.service.TickerCatalogService;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactoryOptions;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;

import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class PriceHistoryHttpPostgresTest {
    @Test
    void servesRealRowsAndNeverInventsMissingHistory() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
            postgres.start();
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").load().migrate();
            var factory = ConnectionFactories.get(ConnectionFactoryOptions.builder()
                    .option(DRIVER, "postgresql").option(HOST, postgres.getHost())
                    .option(PORT, postgres.getFirstMappedPort()).option(DATABASE, postgres.getDatabaseName())
                    .option(USER, postgres.getUsername()).option(PASSWORD, postgres.getPassword()).build());
            PriceHistoryStore store = new PriceHistoryStore(DatabaseClient.create(factory));
            AppProperties properties = new AppProperties();
            properties.setTickers(List.of("AAPL", "MSFT"));
            WebTestClient client = WebTestClient.bindToController(
                    new PriceHistoryController(store, new TickerCatalogService(properties)))
                    .controllerAdvice(new ApiExceptionHandler()).build();
            Instant observed = Instant.parse("2026-11-01T10:00:00Z");
            PriceTick tick = PriceTick.builder().ticker("AAPL").regularMarketPrice(100)
                    .regularMarketChange(1).regularMarketChangePercent(1).regularMarketVolume(1000)
                    .fetchedAt(observed).build();
            assertThat(store.save("AAPL", "http-test-event", tick).block()).isTrue();

            client.get().uri("/api/price/history/aapl?limit=1&from=2026-11-01T00:00:00Z")
                    .exchange().expectStatus().isOk().expectBody()
                    .jsonPath("$[0].ticker").isEqualTo("AAPL")
                    .jsonPath("$[0].price").isEqualTo(100.0)
                    .jsonPath("$[0].observedAt").isEqualTo(observed.toString())
                    .jsonPath("$[0].ingestedAt").exists();
            client.get().uri("/api/price/history/MSFT").exchange().expectStatus().isOk()
                    .expectBody().json("[]");
            client.get().uri("/api/price/history/GOOGL").exchange().expectStatus().is4xxClientError();
            client.get().uri("/api/price/history/AAPL?limit=501").exchange()
                    .expectStatus().isBadRequest();
        }
    }
}
