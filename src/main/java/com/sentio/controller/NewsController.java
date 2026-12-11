package com.sentio.controller;

import com.sentio.model.NewsPage;
import com.sentio.service.NewsQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/news")
@RequiredArgsConstructor
public class NewsController {
    private final NewsQueryService newsQueryService;

    @GetMapping
    public Mono<NewsPage> news(
            @RequestParam(required = false) String ticker,
            @RequestParam(required = false) String sentiment,
            @RequestParam(required = false, name = "q") String query,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        return newsQueryService.search(ticker, sentiment, query, from, to, limit, cursor);
    }
}
