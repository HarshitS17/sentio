package com.sentio.controller;

import com.sentio.model.TickerCatalogItem;
import com.sentio.service.TickerCatalogService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/tickers")
@RequiredArgsConstructor
public class TickerController {
    private final TickerCatalogService tickerCatalogService;

    @GetMapping
    public List<TickerCatalogItem> tickers() {
        return tickerCatalogService.list();
    }
}
