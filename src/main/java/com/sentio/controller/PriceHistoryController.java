package com.sentio.controller;

import com.sentio.model.PriceHistoryItem;
import com.sentio.repository.PriceHistoryStore;
import com.sentio.service.TickerCatalogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import java.time.Instant;

@RestController
@RequestMapping("/api/price/history")
@RequiredArgsConstructor
public class PriceHistoryController {
    private final PriceHistoryStore store;
    private final TickerCatalogService catalog;

    @GetMapping("/{ticker}")
    public Flux<PriceHistoryItem> latest(@PathVariable String ticker,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to) {
        String canonical = catalog.requireCanonical(ticker);
        if (limit < 1 || limit > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be 1..500");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "from must be before to");
        }
        return store.latest(canonical, limit, from, to);
    }
}
