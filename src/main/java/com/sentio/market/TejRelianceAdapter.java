package com.sentio.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Disabled TejHQ RELIANCE adapter. Parsing never grants permission to store exchange data. */
public class TejRelianceAdapter {
    private static final String ISIN = "INE002A01018";
    private final WebClient client;
    private final ObjectMapper mapper;
    private final boolean rightsConfirmed;

    public TejRelianceAdapter(WebClient client, ObjectMapper mapper, boolean rightsConfirmed) {
        this.client = client;
        this.mapper = mapper;
        this.rightsConfirmed = rightsConfirmed;
    }

    public Mono<History> fetch(LocalDate from, LocalDate to, String apiKey) {
        if (!rightsConfirmed) return Mono.error(new IllegalStateException("TejHQ and exchange usage rights unverified"));
        if (from == null || to == null || from.isAfter(to) || to.isAfter(from.plusDays(31)))
            return Mono.error(new IllegalArgumentException("Limit RELIANCE requests to 31 calendar days"));
        if (apiKey == null || apiKey.isBlank()) return Mono.error(new IllegalArgumentException("TejHQ adjusted endpoint requires a key"));
        Mono<String> raw = client.get().uri(uri -> uri.path("/v1/ohlcv/nse/RELIANCE")
                .queryParam("from", from).queryParam("to", to).build()).retrieve()
                .bodyToMono(String.class).timeout(Duration.ofSeconds(15));
        Mono<String> adjusted = client.get().uri(uri -> uri.path("/v1/adjusted/nse/RELIANCE")
                .queryParam("from", from).queryParam("to", to).build())
                .headers(headers -> headers.setBearerAuth(apiKey)).retrieve()
                .bodyToMono(String.class).timeout(Duration.ofSeconds(15));
        Mono<String> actions = client.get().uri("/v1/actions/RELIANCE").retrieve()
                .bodyToMono(String.class).timeout(Duration.ofSeconds(15));
        return Mono.zip(raw, adjusted, actions).map(parts -> parse(parts.getT1(), parts.getT2(),
                parts.getT3(), Instant.now()));
    }

    /** Package-visible for deterministic schema fixtures; no network or storage side effects. */
    History parse(String rawJson, String adjustedJson, String actionsJson, Instant fetchedAt) {
        try {
            JsonNode raw = mapper.readTree(rawJson), adjusted = mapper.readTree(adjustedJson);
            JsonNode actions = mapper.readTree(actionsJson);
            requireRows(raw); requireRows(adjusted); requireRows(actions);
            Map<LocalDate, JsonNode> adjustedByDay = new TreeMap<>();
            adjusted.path("data").forEach(row -> adjustedByDay.put(LocalDate.parse(row.path("date").asText()), row));
            List<Action> corporateActions = new ArrayList<>();
            actions.path("data").forEach(row -> {
                if (!"RELIANCE".equals(row.path("symbol").asText())
                        || !"NSE".equals(row.path("exchange").asText()))
                    throw new IllegalArgumentException("Unexpected corporate-action identity");
                corporateActions.add(new Action(LocalDate.parse(row.path("ex_date").asText()),
                        row.path("type").asText(), row.path("raw_subject").asText(),
                        row.path("isin").asText()));
            });
            List<Bar> bars = new ArrayList<>();
            raw.path("data").forEach(row -> {
                LocalDate date = LocalDate.parse(row.path("date").asText());
                BigDecimal close = decimal(row, "close");
                JsonNode adjustedRow = adjustedByDay.remove(date);
                BigDecimal adjustedClose = optionalDecimal(adjustedRow, "adj_close");
                BigDecimal factor = optionalDecimal(adjustedRow, "adj_factor_cumulative");
                boolean ambiguous = corporateActions.stream().anyMatch(action -> !action.exDate().isBefore(date)
                        && List.of("demerger", "rights", "buyback", "merger").contains(action.type().toLowerCase()));
                AdjustmentQuality quality = adjustedClose == null || factor == null
                        ? AdjustmentQuality.MISSING_ADJUSTMENT
                        : ambiguous ? AdjustmentQuality.AMBIGUOUS_CORPORATE_ACTION
                        : AdjustmentQuality.PROVIDER_REPORTED;
                if (factor != null && adjustedClose != null && close.multiply(factor, MathContext.DECIMAL64)
                        .subtract(adjustedClose).abs().compareTo(new BigDecimal("0.02")) > 0)
                    quality = AdjustmentQuality.FACTOR_MISMATCH;
                if (adjustedRow != null && adjustedRow.hasNonNull("isin")
                        && !ISIN.equals(adjustedRow.path("isin").asText()))
                    quality = AdjustmentQuality.HISTORICAL_ISIN_DIFFERS;
                bars.add(new Bar(date, decimal(row, "open"), decimal(row, "high"),
                        decimal(row, "low"), close, row.path("volume").asLong(), adjustedClose,
                        factor, quality, fetchedAt));
            });
            if (!adjustedByDay.isEmpty()) throw new IllegalArgumentException("Adjusted dates lack raw rows");
            return new History(List.copyOf(bars), List.copyOf(corporateActions), fetchedAt,
                    "https://api.tejhq.dev/v1/ohlcv/nse/RELIANCE",
                    "https://api.tejhq.dev/v1/adjusted/nse/RELIANCE",
                    "https://api.tejhq.dev/v1/actions/RELIANCE");
        } catch (Exception error) {
            throw new IllegalArgumentException("Invalid TejHQ RELIANCE response", error);
        }
    }

    private static void requireRows(JsonNode root) {
        if (!root.path("data").isArray()) throw new IllegalArgumentException("Missing data array");
    }
    private static BigDecimal decimal(JsonNode row, String key) {
        if (row == null || !row.path(key).isNumber()) throw new IllegalArgumentException("Missing " + key);
        return row.path(key).decimalValue();
    }
    private static BigDecimal optionalDecimal(JsonNode row, String key) {
        return row == null || !row.path(key).isNumber() ? null : row.path(key).decimalValue();
    }
    public enum AdjustmentQuality { PROVIDER_REPORTED, MISSING_ADJUSTMENT, FACTOR_MISMATCH,
        AMBIGUOUS_CORPORATE_ACTION, HISTORICAL_ISIN_DIFFERS }
    public record Action(LocalDate exDate, String type, String rawSubject, String reportedIsin) {}
    public record Bar(LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low,
                      BigDecimal rawClose, long volume, BigDecimal adjustedClose,
                      BigDecimal cumulativeFactor, AdjustmentQuality quality, Instant fetchedAt) {}
    public record History(List<Bar> bars, List<Action> actions, Instant fetchedAt,
                          String rawSource, String adjustedSource, String actionsSource) {}
}
