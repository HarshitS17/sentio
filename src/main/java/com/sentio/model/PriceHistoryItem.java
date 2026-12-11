package com.sentio.model;

import java.time.Instant;

/** One stored observation from the existing price-tick feed. */
public record PriceHistoryItem(String eventId, String ticker, double price,
        double priceChange, double changePercent, long volume,
        Instant observedAt, Instant ingestedAt) {}
