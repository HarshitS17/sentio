package com.sentio.market;

import com.sentio.model.ArticleIdentity;
import com.sentio.repository.HistoricalNewsStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/** Backfill ingestion records when Sentio actually first saw a source item. */
@Service
public class HistoricalNewsIngestion {
    private final HistoricalNewsStore store;
    private final SecurityRelevance relevance;
    private final FinancialEventClassifier events;

    @Autowired
    public HistoricalNewsIngestion(HistoricalNewsStore store, SecurityRelevance relevance,
                                   FinancialEventClassifier events) {
        this.store = store;
        this.relevance = relevance;
        this.events = events;
    }

    public HistoricalNewsIngestion(HistoricalNewsStore store, SecurityRelevance relevance) {
        this(store, relevance, new FinancialEventClassifier());
    }

    public Mono<Boolean> ingestBackfill(Candidate candidate) {
        return ingest(candidate, false);
    }

    public Mono<Boolean> ingestLive(Candidate candidate) {
        return ingest(candidate, true);
    }

    private Mono<Boolean> ingest(Candidate candidate, boolean live) {
        if (candidate.licenseStatus() != HistoricalNewsArticle.LicenseStatus.VERIFIED_FOR_RESEARCH)
            return Mono.error(new IllegalArgumentException("Research ingestion rights are unverified"));
        var match = relevance.match(candidate.securityKey(), candidate.headline());
        if (match != HistoricalNewsArticle.MatchQuality.COMPANY_NAME)
            return Mono.error(new IllegalArgumentException("Article security relevance is ambiguous"));
        Instant firstSeen = Instant.now();
        String articleId = ArticleIdentity.create(candidate.securityKey(), StoryIdentity.canonicalUrl(candidate.sourceUrl()),
                candidate.headline(), candidate.publishedAt());
        LocalDate storyDate = candidate.publishedAt() == null
                ? firstSeen.atZone(ZoneOffset.UTC).toLocalDate()
                : candidate.publishedAt().atZone(ZoneOffset.UTC).toLocalDate();
        String storyId = StoryIdentity.storyId(candidate.securityKey(), candidate.headline(), storyDate);
        HistoricalNewsArticle article = new HistoricalNewsArticle(articleId, candidate.securityKey(), storyId,
                candidate.headline(), candidate.publisher(), candidate.sourceUrl(), candidate.publishedAt(),
                candidate.providerAvailableAt(), firstSeen, live, candidate.provider(),
                candidate.licenseStatus(), match, null, null);
        var resolutions = relevance.resolve(candidate.headline());
        var detections = events.classify(candidate.headline(), articleId, storyId, resolutions, firstSeen);
        return store.saveIfAbsent(article)
                .flatMap(inserted -> store.saveIntelligence(articleId, candidate.headline(), firstSeen,
                                resolutions, detections)
                        .then(store.ensureResearchContent(article)).thenReturn(inserted));
    }

    public record Candidate(String securityKey, String headline, String publisher, URI sourceUrl,
                            Instant publishedAt, Instant providerAvailableAt, String provider,
                            HistoricalNewsArticle.LicenseStatus licenseStatus) {}
}
