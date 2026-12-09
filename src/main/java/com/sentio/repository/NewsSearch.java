package com.sentio.repository;

import com.sentio.model.SentimentLabel;

import java.time.Instant;

public record NewsSearch(
        String ticker,
        SentimentLabel sentiment,
        String query,
        Instant from,
        Instant to,
        int limit,
        Instant cursorSortTime,
        String cursorArticleId) {}
