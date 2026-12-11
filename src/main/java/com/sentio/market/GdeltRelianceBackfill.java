package com.sentio.market;

import reactor.core.publisher.Mono;

import java.time.Instant;

/** Explicit bounded import; never runs on startup or treats seen time as publication. */
public class GdeltRelianceBackfill {
    private final GdeltRelianceNewsAdapter source;
    private final HistoricalNewsIngestion ingestion;

    public GdeltRelianceBackfill(GdeltRelianceNewsAdapter source, HistoricalNewsIngestion ingestion) {
        this.source = source;
        this.ingestion = ingestion;
    }

    public Mono<ImportResult> importRange(Instant from, Instant to) {
        return source.articles("NSE_EQ|INE002A01018", from, to)
                .concatMap(item -> ingestion.ingestBackfill(new HistoricalNewsIngestion.Candidate(
                        item.canonicalSecurityKey(), item.headline(), item.publisher(), item.sourceUrl(),
                        null, item.provenance().availableAt(), "GDELT DOC 2.0",
                        HistoricalNewsArticle.LicenseStatus.VERIFIED_FOR_RESEARCH)))
                .collectList()
                .map(results -> new ImportResult(results.size(), results.stream().filter(Boolean::booleanValue).count()));
    }

    public record ImportResult(int acceptedArticles, long insertedArticles) {}
}
