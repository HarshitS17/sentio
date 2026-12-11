package com.sentio.market;

import java.net.URI;
import java.time.Instant;

public record HistoricalNewsArticle(String articleId, String securityKey, String storyId,
                                    String headline, String publisher, URI sourceUrl,
                                    Instant publishedAt, Instant providerAvailableAt,
                                    Instant firstIngestedAt, boolean observedLive,
                                    String provider, LicenseStatus licenseStatus,
                                    MatchQuality matchQuality, Float sentimentScore,
                                    String sentimentModel) {
    public HistoricalNewsArticle {
        if (articleId == null || articleId.isBlank() || securityKey == null || storyId == null
                || headline == null || headline.isBlank() || publisher == null || publisher.isBlank()
                || sourceUrl == null || firstIngestedAt == null || provider == null
                || licenseStatus == null || matchQuality == null)
            throw new IllegalArgumentException("Missing historical news provenance");
        if (publishedAt != null && firstIngestedAt.isBefore(publishedAt))
            throw new IllegalArgumentException("First ingestion precedes publication");
        if (providerAvailableAt != null && firstIngestedAt.isBefore(providerAvailableAt))
            throw new IllegalArgumentException("First ingestion precedes provider availability");
        if (sentimentScore != null && (!Float.isFinite(sentimentScore)
                || sentimentScore < -1 || sentimentScore > 1 || sentimentModel == null))
            throw new IllegalArgumentException("Invalid sentiment provenance");
    }
    public enum LicenseStatus { VERIFIED_FOR_RESEARCH, RESTRICTED, UNVERIFIED }
    public enum MatchQuality { COMPANY_NAME, MANUAL_REVIEW, AMBIGUOUS }
}
