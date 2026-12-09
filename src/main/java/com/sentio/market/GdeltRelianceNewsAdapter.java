package com.sentio.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/** Bounded GDELT headline/URL metadata adapter; never fetches publisher article bodies. */
public class GdeltRelianceNewsAdapter implements IndianFinancialNewsProvider {
    private static final String RELIANCE = "NSE_EQ|INE002A01018";
    private static final DateTimeFormatter QUERY_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneOffset.UTC);
    private final WebClient client;
    private final ObjectMapper mapper;

    public GdeltRelianceNewsAdapter(WebClient client, ObjectMapper mapper) {
        this.client = client;
        this.mapper = mapper;
    }

    @Override
    public Flux<IndianFinancialNews> articles(String securityKey, Instant from, Instant to) {
        if (!RELIANCE.equals(securityKey) || from == null || to == null || !from.isBefore(to)
                || Duration.between(from, to).compareTo(Duration.ofDays(7)) > 0)
            return Flux.error(new IllegalArgumentException("Only bounded RELIANCE queries are supported"));
        return client.get().uri(builder -> builder.path("/api/v2/doc/doc")
                        .queryParam("query", "\"Reliance Industries\"")
                        .queryParam("mode", "artlist").queryParam("format", "json")
                        .queryParam("maxrecords", 50)
                        .queryParam("startdatetime", QUERY_TIME.format(from))
                        .queryParam("enddatetime", QUERY_TIME.format(to)).build())
                .retrieve().bodyToMono(String.class).timeout(Duration.ofSeconds(15))
                .flatMapMany(body -> {
                    try {
                        JsonNode root = mapper.readTree(body);
                        if (!root.path("articles").isArray())
                            return Flux.error(new IllegalStateException("GDELT did not return an article list"));
                        return Flux.fromIterable(root.path("articles"))
                                .map(this::parseArticle)
                                .filter(article -> !article.provenance().availableAt().isBefore(from)
                                        && article.provenance().availableAt().isBefore(to));
                    } catch (Exception error) {
                        return Flux.error(new IllegalStateException("Invalid GDELT response", error));
                    }
                });
    }

    private IndianFinancialNews parseArticle(JsonNode node) {
        try {
            String headline = node.path("title").asText();
            URI url = URI.create(node.path("url").asText());
            if (!"https".equalsIgnoreCase(url.getScheme()) && !"http".equalsIgnoreCase(url.getScheme()))
                throw new IllegalArgumentException("Invalid publisher URL");
            String publisher = node.path("domain").asText();
            String seen = node.path("seendate").asText();
            Instant available = seen.contains("-") ? Instant.parse(seen)
                    : LocalDateTime.parse(seen.replace("Z", ""),
                            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")).toInstant(ZoneOffset.UTC);
            Instant now = Instant.now();
            return new IndianFinancialNews(RELIANCE, headline, publisher, url, null, now,
                    new MarketDataProvenance("GDELT DOC 2.0", "https://www.gdeltproject.org/",
                            available, available, now, MarketDataProvenance.Quality.PROVISIONAL));
        } catch (RuntimeException error) {
            throw new IllegalStateException("Incomplete GDELT article metadata", error);
        }
    }
}
