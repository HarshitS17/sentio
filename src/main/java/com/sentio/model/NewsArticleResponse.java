package com.sentio.model;

import java.time.Instant;

public record NewsArticleResponse(
        String articleId,
        String ticker,
        String title,
        String description,
        String sourceUrl,
        String sourceName,
        Instant publishedAt,
        Instant ingestedAt,
        float sentimentScore,
        SentimentLabel sentimentLabel,
        Instant sentimentScoredAt,
        String sentimentModel) {}
