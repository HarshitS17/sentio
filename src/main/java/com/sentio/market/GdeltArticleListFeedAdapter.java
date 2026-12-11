package com.sentio.market;

import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.Map;
import java.util.function.Consumer;

/** One manual read of GDELT's official rolling Article List RSS feed. */
public final class GdeltArticleListFeedAdapter {
    public static final String SOURCE_ID = "GDELT_GAL_RSS";
    public static final String PERMISSION_REF = "https://gdeltproject.org/about.html";
    public static final String PROVENANCE_REF =
            "https://blog.gdeltproject.org/announcing-the-gdelt-article-list-rss-feed/";
    public static final String SCHEMA_VERSION = "gdelt-gal-rss-metadata-v1";
    public static final String FEED_URL = "https://data.gdeltproject.org/gdeltv3/gal/feed.rss";
    private static final int MAX_BODY_BYTES = 4 * 1024 * 1024;
    private final WebClient client;
    private final Duration deadline;
    private final IndiaFirstIssuerMatcher issuerMatcher;
    private final Consumer<Snapshot> snapshotObserver;

    public GdeltArticleListFeedAdapter(WebClient client, Duration deadline) {
        this(client, deadline, snapshot -> {});
    }

    public GdeltArticleListFeedAdapter(WebClient client, Duration deadline,
                                       Consumer<Snapshot> snapshotObserver) {
        if (client == null || deadline == null || deadline.isNegative() || deadline.isZero())
            throw new IllegalArgumentException("Invalid feed client or deadline");
        this.client = client;
        this.deadline = deadline;
        this.snapshotObserver = java.util.Objects.requireNonNull(snapshotObserver);
        this.issuerMatcher = new IndiaFirstIssuerMatcher(new NseSecurityCatalog(), new SecurityRelevance());
    }

    public Mono<Batch> fetch(int maxCandidates) {
        if (maxCandidates < 1 || maxCandidates > 10)
            return Mono.error(new IllegalArgumentException("Feed candidate limit must be 1–10"));
        return client.get().uri("/gdeltv3/gal/feed.rss")
                .exchangeToMono(response -> {
                    HttpStatusCode status = response.statusCode();
                    if (status.is3xxRedirection())
                        return Mono.error(new FeedFailure(FailureKind.UNEXPECTED_REDIRECT,
                                status.value(), null, null));
                    if (!status.is2xxSuccessful()) return response.createException().flatMap(Mono::error);
                    long length = response.headers().contentLength().orElse(-1);
                    if (length > MAX_BODY_BYTES)
                        return Mono.error(new FeedFailure(FailureKind.OVERSIZED_RESPONSE,
                                status.value(), null, null));
                    return response.bodyToMono(byte[].class)
                            .switchIfEmpty(Mono.error(new FeedFailure(
                                    FailureKind.MALFORMED_XML, status.value(), null, null)))
                            .map(body -> new Received(status.value(), body));
                })
                .timeout(deadline)
                .onErrorMap(error -> classify(error))
                .map(received -> {
                    snapshotObserver.accept(new Snapshot(received.status(), Instant.now(), received.body()));
                    Batch parsed = parse(received.body(), maxCandidates);
                    return new Batch(received.status(), parsed.feedEntries(),
                            parsed.issuerPrefiltered(), parsed.candidates(), parsed.coverage());
                });
    }

    static FeedFailure classify(Throwable error) {
        if (error instanceof FeedFailure feedFailure) return feedFailure;
        if (error instanceof DataBufferLimitException)
            return new FeedFailure(FailureKind.OVERSIZED_RESPONSE, null, null, error);
        GdeltProspectiveMetadataAdapter.AccessFailure source = GdeltProspectiveMetadataAdapter.classify(error);
        FailureKind kind = switch (source.kind()) {
            case RATE_LIMIT -> FailureKind.RATE_LIMIT;
            case HTTP_ERROR -> FailureKind.HTTP_ERROR;
            case CONNECTION_TIMEOUT -> FailureKind.CONNECTION_TIMEOUT;
            case TLS_HANDSHAKE_TIMEOUT -> FailureKind.TLS_HANDSHAKE_TIMEOUT;
            case RESPONSE_TIMEOUT -> FailureKind.RESPONSE_TIMEOUT;
            case OVERALL_DEADLINE -> FailureKind.OVERALL_DEADLINE;
            case TRANSPORT_ERROR -> FailureKind.TRANSPORT_ERROR;
        };
        return new FeedFailure(kind, source.httpStatus(), source.retryAfter(), error);
    }

    public Batch parse(byte[] body, int maxCandidates) {
        if (body == null || body.length == 0 || body.length > MAX_BODY_BYTES || maxCandidates < 1
                || maxCandidates > 10)
            throw new FeedFailure(FailureKind.OVERSIZED_RESPONSE, null, null, null);
        String xml = new String(body, StandardCharsets.UTF_8);
        String upper = xml.toUpperCase(Locale.ROOT);
        if (upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY"))
            throw new FeedFailure(FailureKind.UNSAFE_XML, null, null, null);
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setXMLResolver((publicId, systemId, baseUri, namespace) -> {
            throw new XMLStreamException("External XML resolution disabled");
        });
        List<Item> items = new ArrayList<>();
        String channelDate = null;
        boolean inItem = false;
        boolean rss = false;
        try {
            XMLStreamReader reader = factory.createXMLStreamReader(new ByteArrayInputStream(body), "UTF-8");
            try {
                Item item = null;
                while (reader.hasNext()) {
                    int event = reader.next();
                    if (event == XMLStreamConstants.DTD)
                        throw new FeedFailure(FailureKind.UNSAFE_XML, null, null, null);
                    if (event == XMLStreamConstants.START_ELEMENT) {
                        String element = reader.getLocalName();
                        if (element.equals("rss")) rss = true;
                        else if (element.equals("item")) { inItem = true; item = new Item(); }
                        else if (inItem && (element.equals("title") || element.equals("link")
                                || element.equals("pubDate"))) {
                            String value = reader.getElementText().trim();
                            if (element.equals("title")) item.title = value;
                            else if (element.equals("link")) item.url = value;
                            else item.date = value;
                        } else if (!inItem && element.equals("lastBuildDate"))
                            channelDate = reader.getElementText().trim();
                    } else if (event == XMLStreamConstants.END_ELEMENT && reader.getLocalName().equals("item")) {
                        items.add(item);
                        inItem = false;
                    }
                }
            } finally { reader.close(); }
        } catch (FeedFailure failure) { throw failure; }
        catch (XMLStreamException error) {
            throw new FeedFailure(FailureKind.MALFORMED_XML, null, null, error);
        }
        if (!rss) throw new FeedFailure(FailureKind.MALFORMED_XML, null, null, null);

        List<GdeltProspectiveMetadataAdapter.ParseResult> selected = new ArrayList<>();
        Set<String> urls = new HashSet<>();
        int issuerPrefiltered = 0;
        int ambiguous = 0, unmatched = 0, otherRejected = 0;
        Map<String, Integer> matches = new HashMap<>();
        for (Item item : items) {
            var finding = issuerMatcher.match(item.title);
            if (!issuerMatcher.potential(item.title)) { unmatched++; continue; }
            issuerPrefiltered++;
            if (finding.accepted()) matches.merge(finding.security().symbol(), 1, Integer::sum);
            else if (finding.reason().equals("AMBIGUOUS_ALIAS")
                    || finding.reason().equals("MULTI_ISSUER_OR_ALIAS")) ambiguous++;
            else otherRejected++;
            if (selected.size() >= maxCandidates) continue;
            try {
                URI url = URI.create(item.url == null ? "" : item.url).normalize();
                if (!("https".equalsIgnoreCase(url.getScheme()) || "http".equalsIgnoreCase(url.getScheme()))
                        || url.getHost() == null || url.getUserInfo() != null)
                    throw new IllegalArgumentException("Invalid publisher URL");
                String normalizedUrl = url.toString().split("#", 2)[0];
                if (item.title.isBlank() || item.title.length() > 1000 || normalizedUrl.length() > 4000)
                    throw new IllegalArgumentException("Invalid title or URL length");
                String rawDate = item.date == null || item.date.isBlank() ? channelDate : item.date;
                Instant feedTime = null;
                String normalizedTime = null;
                if (rawDate != null && !rawDate.isBlank()) {
                    try { feedTime = ZonedDateTime.parse(rawDate, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant(); }
                    catch (DateTimeParseException badRfc) {
                        try { feedTime = Instant.parse(rawDate); }
                        catch (DateTimeParseException badIso) { throw new IllegalArgumentException("Invalid feed timestamp"); }
                    }
                    normalizedTime = feedTime.toString();
                }
                String domain = url.getHost().toLowerCase(Locale.ROOT);
                if (!urls.add(normalizedUrl)) {
                    selected.add(new GdeltProspectiveMetadataAdapter.ParseResult(null, "DUPLICATE_URL"));
                    continue;
                }
                String recordId = sha256(normalizedUrl);
                String checksum = sha256(normalizedUrl + "\n" + item.title + "\n"
                        + domain + "\n" + (rawDate == null ? "" : rawDate));
                var candidate = new GdeltProspectiveMetadataAdapter.Candidate(recordId, checksum,
                        item.title, domain, normalizedUrl, normalizedTime, feedTime);
                selected.add(new GdeltProspectiveMetadataAdapter.ParseResult(candidate, null));
            } catch (RuntimeException invalid) {
                selected.add(new GdeltProspectiveMetadataAdapter.ParseResult(null, "INVALID_FEED_METADATA"));
            }
        }
        return new Batch(200, items.size(), issuerPrefiltered, List.copyOf(selected),
                new Coverage(Map.copyOf(matches), ambiguous, unmatched, otherRejected));
    }

    private static String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static final class Item { String title; String url; String date; }
    private record Received(int status, byte[] body) {}
    public record Snapshot(int httpStatus, Instant retrievedAt, byte[] body) {}
    public record Coverage(Map<String, Integer> titleMatchesByIssuer,
                           int ambiguous, int unmatched, int otherRejected) {}
    public record Batch(int httpStatus, int feedEntries, int issuerPrefiltered,
                        List<GdeltProspectiveMetadataAdapter.ParseResult> candidates,
                        Coverage coverage) {}
    public enum FailureKind { RATE_LIMIT, HTTP_ERROR, UNEXPECTED_REDIRECT, OVERSIZED_RESPONSE,
        UNSAFE_XML, MALFORMED_XML, CONNECTION_TIMEOUT, TLS_HANDSHAKE_TIMEOUT,
        RESPONSE_TIMEOUT, OVERALL_DEADLINE, TRANSPORT_ERROR }
    public static final class FeedFailure extends RuntimeException {
        private final FailureKind kind;
        private final Integer httpStatus;
        private final Duration retryAfter;
        private FeedFailure(FailureKind kind, Integer status, Duration retryAfter, Throwable cause) {
            super("GDELT feed " + kind + (status == null ? "" : " HTTP " + status)
                    + (retryAfter == null ? "" : " Retry-After " + retryAfter.toSeconds() + "s"), cause);
            this.kind = kind; this.httpStatus = status; this.retryAfter = retryAfter;
        }
        public FailureKind kind() { return kind; }
        public Integer httpStatus() { return httpStatus; }
        public Duration retryAfter() { return retryAfter; }
    }
}
