package com.sentio.market;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Conservative five-issuer NSE pilot; short aliases never establish identity alone. */
public final class IndiaFirstIssuerMatcher {
    public static final String VERSION = "india-news-pilot-1";
    private static final Map<String, String> REVIEWED = new LinkedHashMap<>();
    static {
        REVIEWED.put("RELIANCE", "INE002A01018");
        REVIEWED.put("TCS", "INE467B01029");
        REVIEWED.put("INFY", "INE009A01021");
        REVIEWED.put("HDFCBANK", "INE040A01034");
        REVIEWED.put("ICICIBANK", "INE090A01021");
    }
    private static final Pattern PILOT_TERMS = Pattern.compile(
            "(?i)(?<![\\p{L}\\p{N}])(?:reliance|ril|tcs|tata consultancy services|infosys|infy|hdfcbank|hdfc|icicibank|icici)(?![\\p{L}\\p{N}])");
    private static final Map<String, Pattern> SHORT_ALIASES = Map.of(
            "RELIANCE", wordAny("Reliance", "RIL"), "TCS", word("TCS"),
            "INFY", word("INFY"), "HDFCBANK", wordAny("HDFC", "HDFCBANK"),
            "ICICIBANK", wordAny("ICICI", "ICICIBANK"));
    private static final Pattern OTHER_ALIAS = word("SBI");
    private static final Pattern SUBSIDIARY = Pattern.compile(
            "(?i)\\b(?:Infosys\\s+(?:BPM|Consulting)|Reliance\\s+(?:Retail|Jio)|"
                    + "HDFC\\s+(?:Life|AMC)|ICICI\\s+(?:Lombard|Prudential)|"
                    + "(?:Reliance Industries|Tata Consultancy Services|HDFC Bank|ICICI Bank)"
                    + "\\s+(?:subsidiary|unit))\\b");
    private static final Pattern NEGATED = Pattern.compile(
            "(?i)\\b(?:not|rather than|instead of)\\s+(?:the\\s+)?"
                    + "(?:Reliance Industries|Tata Consultancy Services|Infosys|HDFC Bank|ICICI Bank)\\b");

    private final Map<String, NseSecurityCatalog.NseSecurity> enabled;
    private final SecurityRelevance resolver;

    public IndiaFirstIssuerMatcher(NseSecurityCatalog catalog, SecurityRelevance resolver) {
        this.resolver = resolver;
        Map<String, NseSecurityCatalog.NseSecurity> found = new LinkedHashMap<>();
        REVIEWED.forEach((symbol, isin) -> catalog.find(symbol)
                .filter(security -> "EQ".equals(security.series()) && isin.equals(security.isin())
                        && NseSecurityCatalog.referenceSource().equals(security.sourceUrl()))
                .ifPresent(security -> found.put(symbol, security)));
        enabled = Map.copyOf(found);
    }

    public List<NseSecurityCatalog.NseSecurity> enabled() {
        List<NseSecurityCatalog.NseSecurity> ordered = new ArrayList<>();
        REVIEWED.keySet().forEach(symbol -> {
            if (enabled.containsKey(symbol)) ordered.add(enabled.get(symbol));
        });
        return List.copyOf(ordered);
    }

    public boolean potential(String headline) {
        return headline != null && PILOT_TERMS.matcher(headline).find();
    }

    public Match match(String headline) {
        if (!potential(headline)) return new Match(null, "NO_PILOT_REFERENCE");
        List<SecurityRelevance.Resolution> strong = resolver.resolve(headline).stream()
                .filter(r -> !r.ambiguous() && r.quality() == SecurityRelevance.Quality.STRONG)
                .toList();
        if (strong.size() > 1) return new Match(null, "MULTI_ISSUER");
        if (strong.isEmpty()) return new Match(null, "AMBIGUOUS_ALIAS");
        SecurityRelevance.Resolution only = strong.get(0);
        NseSecurityCatalog.NseSecurity security = enabled.values().stream()
                .filter(item -> item.canonicalKey().equals(only.securityKey())).findFirst().orElse(null);
        if (security == null) return new Match(null, "UNVERIFIED_IDENTIFIER");
        if (SUBSIDIARY.matcher(headline).find()) return new Match(null, "SUBSIDIARY_OR_PRODUCT");
        if (NEGATED.matcher(headline).find()) return new Match(null, "NEGATED_ISSUER");
        for (var alias : SHORT_ALIASES.entrySet()) {
            if (!alias.getKey().equals(security.symbol()) && alias.getValue().matcher(headline).find())
                return new Match(null, "MULTI_ISSUER_OR_ALIAS");
        }
        if (OTHER_ALIAS.matcher(headline).find()) return new Match(null, "MULTI_ISSUER_OR_ALIAS");
        return new Match(security, "VERIFIED_SINGLE_ISSUER");
    }

    private static Pattern word(String text) {
        return wordAny(text);
    }

    private static Pattern wordAny(String... texts) {
        return Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(?:"
                + String.join("|", Arrays.stream(texts).map(Pattern::quote).toList()) + ")"
                + "(?![\\p{L}\\p{N}])");
    }

    public record Match(NseSecurityCatalog.NseSecurity security, String reason) {
        public boolean accepted() { return security != null; }
    }
}
