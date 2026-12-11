package com.sentio.market;

import java.time.Instant;

/** Source and availability are explicit so research never assumes data was known earlier. */
public record MarketDataProvenance(String provider, String sourceUrl, Instant observedAt,
                                   Instant availableAt, Instant ingestedAt, Quality quality) {
    public MarketDataProvenance {
        if (provider == null || provider.isBlank() || availableAt == null || ingestedAt == null || quality == null)
            throw new IllegalArgumentException("Provider, availability, ingestion and quality are required");
        if (ingestedAt.isBefore(availableAt))
            throw new IllegalArgumentException("Ingestion cannot precede source availability");
    }

    public enum Quality { VERIFIED, PROVISIONAL, STALE, UNAVAILABLE }
}
