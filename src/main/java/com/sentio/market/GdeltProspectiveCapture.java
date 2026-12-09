package com.sentio.market;

import com.sentio.repository.ProspectiveObservationStore;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

/** Operator-triggered GDELT metadata capture for one reviewed NSE issuer. */
public class GdeltProspectiveCapture {
    public static final String SECURITY = "NSE_EQ|INE002A01018";
    public static final String TICKER = "RELIANCE";
    private final GdeltProspectiveMetadataAdapter adapter;
    private final SecurityRelevance relevance;
    private final IndiaFirstIssuerMatcher indiaMatcher;
    private final ProspectiveSourcePermissions permissions;
    private final ProspectiveObservationStore store;

    public GdeltProspectiveCapture(GdeltProspectiveMetadataAdapter adapter, SecurityRelevance relevance,
                                   ProspectiveSourcePermissions permissions, ProspectiveObservationStore store) {
        this.adapter = adapter;
        this.relevance = relevance;
        this.indiaMatcher = new IndiaFirstIssuerMatcher(new NseSecurityCatalog(), relevance);
        this.permissions = permissions;
        this.store = store;
    }

    public Mono<Report> captureOnce(Instant from, Instant to, int maxCandidates) {
        return capture(new Source(GdeltProspectiveMetadataAdapter.SOURCE_ID,
                GdeltProspectiveMetadataAdapter.PERMISSION_REF,
                GdeltProspectiveMetadataAdapter.PROVENANCE_REF, "gdelt-doc-metadata-v1"),
                () -> adapter.fetch(from, to, maxCandidates));
    }

    public Mono<FeedReport> captureFeedOnce(GdeltArticleListFeedAdapter feed, int maxCandidates) {
        Source source = new Source(GdeltArticleListFeedAdapter.SOURCE_ID,
                GdeltArticleListFeedAdapter.PERMISSION_REF,
                GdeltArticleListFeedAdapter.PROVENANCE_REF,
                GdeltArticleListFeedAdapter.SCHEMA_VERSION);
        return Mono.defer(() -> {
            requireFeed(source);
            return feed.fetch(maxCandidates).flatMap(batch -> captureFeedBatch(source, batch));
        });
    }

    /** Replay retained bytes locally after the same grant checks; does not use HTTP. */
    public Mono<FeedReport> captureRetainedFeed(GdeltArticleListFeedAdapter.Batch batch) {
        Source source = new Source(GdeltArticleListFeedAdapter.SOURCE_ID,
                GdeltArticleListFeedAdapter.PERMISSION_REF,
                GdeltArticleListFeedAdapter.PROVENANCE_REF,
                GdeltArticleListFeedAdapter.SCHEMA_VERSION);
        return Mono.defer(() -> {
            requireFeed(source);
            return captureFeedBatch(source, batch);
        });
    }

    private Mono<FeedReport> captureFeedBatch(Source source, GdeltArticleListFeedAdapter.Batch batch) {
        return captureResults(source, batch.candidates(), true)
                .map(report -> new FeedReport(batch.httpStatus(), batch.feedEntries(),
                        batch.issuerPrefiltered(), report, batch.coverage()));
    }

    private void requireFeed(Source source) {
        if (indiaMatcher.enabled().isEmpty())
            throw new IllegalArgumentException("No verified NSE pilot identifiers");
        for (var security : indiaMatcher.enabled()) {
            permissions.requireSource(source.id(), ProspectiveObservation.Type.NEWS,
                    security.canonicalKey(), security.symbol(), source.permission(), source.provenance());
        }
    }

    private Mono<Report> capture(Source source,
                                 Supplier<Mono<List<GdeltProspectiveMetadataAdapter.ParseResult>>> fetch) {
        return Mono.defer(() -> {
            require(source);
            return fetch.get().flatMap(results -> captureResults(source, results, false));
        });
    }

    private void require(Source source) {
        permissions.requireSource(source.id(), ProspectiveObservation.Type.NEWS, SECURITY, TICKER,
                source.permission(), source.provenance());
    }

    private Mono<Report> captureResults(Source source,
                                        List<GdeltProspectiveMetadataAdapter.ParseResult> results,
                                        boolean indiaFeed) {
        return Flux.fromIterable(results)
                    .concatMap(result -> captureCandidate(source, result, indiaFeed))
                    .collectList()
                    .map(outcomes -> new Report(outcomes.size(),
                            (int) outcomes.stream().filter(o -> o.status.equals("INSERTED")).count(),
                            (int) outcomes.stream().filter(o -> o.status.equals("DUPLICATE")).count(),
                            outcomes.stream().filter(o -> o.status.startsWith("REJECTED:"))
                                    .map(o -> o.status.substring(9)).toList()));
    }

    private Mono<Outcome> captureCandidate(Source source,
                                            GdeltProspectiveMetadataAdapter.ParseResult result,
                                            boolean indiaFeed) {
        if (result.rejection() != null)
            return Mono.just(new Outcome("REJECTED:" + result.rejection()));
        var candidate = result.candidate();
        String securityKey = SECURITY;
        String ticker = TICKER;
        if (indiaFeed) {
            var match = indiaMatcher.match(candidate.title());
            if (!match.accepted()) return Mono.just(new Outcome("REJECTED:" + match.reason()));
            securityKey = match.security().canonicalKey();
            ticker = match.security().symbol();
        } else {
            var matches = relevance.resolve(candidate.title()).stream()
                    .filter(r -> !r.ambiguous() && r.quality() == SecurityRelevance.Quality.STRONG)
                    .toList();
            if (matches.size() != 1 || !SECURITY.equals(matches.get(0).securityKey()))
                return Mono.just(new Outcome("REJECTED:ISSUER_NOT_UNAMBIGUOUS"));
        }
        if (candidate.seen() != null && candidate.seen().isAfter(Instant.now()))
            return Mono.just(new Outcome("REJECTED:FUTURE_GDELT_SEEN_TIME"));
        final String matchedKey = securityKey;
        final String matchedTicker = ticker;
        return store.latestId(source.id(), candidate.recordId(),
                        ProspectiveObservation.Type.NEWS)
                .defaultIfEmpty("")
                .flatMap(previous -> {
                    var observation = new ProspectiveObservation(ProspectiveObservation.Type.NEWS,
                            matchedKey, matchedTicker, source.id(),
                            candidate.recordId(), candidate.sourceUrl(), candidate.seen(),
                            candidate.rawSeen(), candidate.seen() == null ? null : "UTC",
                            null, null, candidate.title(),
                            candidate.domain(), null, candidate.checksum(), source.schemaVersion(),
                            previous.isEmpty() ? null : previous,
                            source.provenance(), source.permission());
                    return store.save(observation).map(inserted ->
                            new Outcome(inserted ? "INSERTED" : "DUPLICATE"));
                })
                .onErrorResume(error -> Mono.just(new Outcome("REJECTED:PERSISTENCE_FAILED")));
    }

    private record Outcome(String status) {}
    private record Source(String id, String permission, String provenance, String schemaVersion) {}
    public record Report(int retrieved, int inserted, int duplicates, List<String> rejections) {
        public int rejected() { return rejections.size(); }
    }
    public record FeedReport(int httpStatus, int feedEntries, int issuerPrefiltered, Report capture,
                             GdeltArticleListFeedAdapter.Coverage coverage) {}
}
