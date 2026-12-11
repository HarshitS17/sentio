package com.sentio.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * A raw news headline scraped from Yahoo Finance RSS.
 * This is the INPUT to the pipeline — it hasn't been scored yet.
 *
 * Created by: RssScraper (Phase 4)
 * Published to: Kafka "raw-news" topic
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NewsArticle {
    private String articleId;       // Stable SHA-256 identity used for durable deduplication
    private String ticker;
    private String title;        // headline text, e.g. "Apple beats Q3 earnings"
    private String description;  // article summary/snippet from the RSS feed
    private String sourceName;   // source title supplied by the RSS feed, when present
    private Instant publishedAt; // null when the RSS entry does not provide it
    private Instant ingestedAt;
    private String sourceUrl;    // link back to the full article
}
