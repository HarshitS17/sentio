package com.sentio.market;

import java.net.URI;
import java.time.Instant;

public record IndianFinancialNews(String canonicalSecurityKey, String headline, String publisher, URI sourceUrl,
                                  Instant publishedAt, Instant ingestedAt,
                                  MarketDataProvenance provenance) {
    public IndianFinancialNews {
        if (canonicalSecurityKey == null || headline == null || headline.isBlank()
                || publisher == null || publisher.isBlank()
                || sourceUrl == null || ingestedAt == null || provenance == null)
            throw new IllegalArgumentException("Invalid financial news item");
        if (publishedAt != null && ingestedAt.isBefore(publishedAt))
            throw new IllegalArgumentException("News ingestion cannot precede publication");
    }
}
