package com.sentio.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeoutException;

/** Manual, bounded GDELT DOC metadata retrieval; never requests publisher bodies. */
public class GdeltProspectiveMetadataAdapter {
    public static final String SOURCE_ID = "GDELT_DOC_2";
    public static final String PERMISSION_REF = "https://gdeltproject.org/about.html";
    public static final String PROVENANCE_REF = "https://blog.gdeltproject.org/gdelt-doc-2-0-api-debuts/";
    private static final DateTimeFormatter QUERY = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter SEEN = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssX");
    private final WebClient client;
    private final ObjectMapper mapper;
    private final Duration retryBase;
    private final Duration overallDeadline;

    public GdeltProspectiveMetadataAdapter(WebClient client, ObjectMapper mapper) {
        this(client, mapper, Duration.ofSeconds(2), Duration.ofSeconds(55));
    }

    GdeltProspectiveMetadataAdapter(WebClient client, ObjectMapper mapper, Duration retryBase) {
        this(client, mapper, retryBase, Duration.ofSeconds(55));
    }

    public GdeltProspectiveMetadataAdapter(WebClient client, ObjectMapper mapper,
                                           Duration retryBase, Duration overallDeadline) {
        this.client = client;
        this.mapper = mapper;
        this.retryBase = retryBase;
        this.overallDeadline = overallDeadline;
    }

    public Mono<List<ParseResult>> fetch(Instant from, Instant to, int maxCandidates) {
        if (from == null || to == null || !from.isBefore(to) || maxCandidates < 1 || maxCandidates > 10
                || Duration.between(from, to).compareTo(Duration.ofDays(2)) > 0)
            return Mono.error(new IllegalArgumentException("GDELT request must be bounded to 1–10 records and 2 days"));
        return client.get().uri(builder -> builder.path("/api/v2/doc/doc")
                        .queryParam("query", "\"Reliance Industries\"")
                        .queryParam("mode", "artlist").queryParam("format", "json")
                        .queryParam("maxrecords", maxCandidates)
                        .queryParam("startdatetime", QUERY.format(from))
                        .queryParam("enddatetime", QUERY.format(to)).build())
                .retrieve().bodyToMono(String.class)
                .retryWhen(Retry.backoff(2, retryBase)
                        .maxBackoff(retryBase.multipliedBy(2))
                        .jitter(0d)
                        .filter(error -> error instanceof WebClientResponseException response
                                && response.getStatusCode().is5xxServerError()))
                .timeout(overallDeadline)
                .onErrorMap(GdeltProspectiveMetadataAdapter::classify)
                .map(body -> parse(body, maxCandidates));
    }

    static AccessFailure classify(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && !(cause instanceof WebClientResponseException)
                && !(cause instanceof TimeoutException)
                && !(cause instanceof io.netty.handler.ssl.SslHandshakeTimeoutException)
                && !(cause instanceof io.netty.channel.ConnectTimeoutException)
                && !(cause instanceof io.netty.handler.timeout.ReadTimeoutException)) {
            cause = cause.getCause();
        }
        if (cause instanceof WebClientResponseException response) {
            int status = response.getStatusCode().value();
            Duration cooldown = status == 429 ? retryAfter(response.getHeaders().getFirst("Retry-After")) : null;
            return new AccessFailure(status == 429 ? Kind.RATE_LIMIT : Kind.HTTP_ERROR,
                    status, cooldown, error);
        }
        if (cause instanceof io.netty.handler.ssl.SslHandshakeTimeoutException)
            return new AccessFailure(Kind.TLS_HANDSHAKE_TIMEOUT, null, null, error);
        if (cause instanceof io.netty.channel.ConnectTimeoutException)
            return new AccessFailure(Kind.CONNECTION_TIMEOUT, null, null, error);
        if (cause instanceof io.netty.handler.timeout.ReadTimeoutException)
            return new AccessFailure(Kind.RESPONSE_TIMEOUT, null, null, error);
        if (cause instanceof TimeoutException)
            return new AccessFailure(Kind.OVERALL_DEADLINE, null, null, error);
        return new AccessFailure(Kind.TRANSPORT_ERROR, null, null, error);
    }

    static Duration retryAfter(String value) {
        if (value == null || value.isBlank()) return null;
        try { return Duration.ofSeconds(Math.max(0, Long.parseLong(value.trim()))); }
        catch (NumberFormatException ignored) {
            try {
                Duration remaining = Duration.between(Instant.now(),
                        ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
                return remaining.isNegative() ? Duration.ZERO : remaining;
            } catch (DateTimeParseException invalid) { return null; }
        }
    }

    public enum Kind { RATE_LIMIT, HTTP_ERROR, CONNECTION_TIMEOUT, TLS_HANDSHAKE_TIMEOUT,
        RESPONSE_TIMEOUT, OVERALL_DEADLINE, TRANSPORT_ERROR }
    public static final class AccessFailure extends RuntimeException {
        private final Kind kind;
        private final Integer httpStatus;
        private final Duration retryAfter;

        private AccessFailure(Kind kind, Integer status, Duration retryAfter, Throwable cause) {
            super("GDELT " + kind + (status == null ? "" : " HTTP " + status)
                    + (retryAfter == null ? "" : " Retry-After " + retryAfter.toSeconds() + "s"), cause);
            this.kind = kind;
            this.httpStatus = status;
            this.retryAfter = retryAfter;
        }
        public Kind kind() { return kind; }
        public Integer httpStatus() { return httpStatus; }
        public Duration retryAfter() { return retryAfter; }
    }

    public List<ParseResult> parse(String body, int maxCandidates) {
        try {
            JsonNode root = mapper.readTree(body);
            JsonNode articles = root.path("articles");
            if (!articles.isArray() || articles.size() > maxCandidates)
                throw new IllegalArgumentException("Malformed or oversized GDELT article list");
            List<ParseResult> results = new ArrayList<>();
            for (JsonNode article : articles) {
                try { results.add(new ParseResult(parseArticle(article), null)); }
                catch (RuntimeException error) { results.add(new ParseResult(null, "INVALID_GDELT_METADATA")); }
            }
            return List.copyOf(results);
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalArgumentException("Malformed GDELT JSON", error);
        }
    }

    private Candidate parseArticle(JsonNode node) {
        String title = node.path("title").asText("").trim();
        String domain = node.path("domain").asText("").trim();
        String rawSeen = node.path("seendate").asText("").trim();
        String rawUrl = node.path("url").asText("").trim();
        if (title.isBlank() || domain.isBlank() || rawSeen.isBlank() || rawUrl.isBlank())
            throw new IllegalArgumentException("Missing metadata field");
        URI url = URI.create(rawUrl);
        if (!"https".equalsIgnoreCase(url.getScheme()) && !"http".equalsIgnoreCase(url.getScheme()))
            throw new IllegalArgumentException("Invalid metadata URL");
        if (url.getHost() == null || url.getUserInfo() != null)
            throw new IllegalArgumentException("Invalid publisher host");
        Instant seen = OffsetDateTime.parse(rawSeen, SEEN).toInstant();
        String language = node.path("language").asText("").trim();
        String recordId = sha256(rawUrl + "\n" + rawSeen);
        String checksum = sha256(rawUrl + "\n" + rawSeen + "\n" + title + "\n" + domain
                + "\n" + language);
        return new Candidate(recordId, checksum, title, domain, rawUrl, rawSeen, seen);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    public record Candidate(String recordId, String checksum, String title, String domain,
                            String sourceUrl, String rawSeen, Instant seen) {}
    public record ParseResult(Candidate candidate, String rejection) {}
}
