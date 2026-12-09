package com.sentio.market;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Versioned, deliberately conservative resolver for the seven verified NSE pilot securities. */
@Component
public class SecurityRelevance {
    public static final String VERSION = "pilot-rules-1";
    private static final Map<String, String> NAMES = Map.of(
            "INE397D01024", "Bharti Airtel", "INE040A01034", "HDFC Bank",
            "INE090A01021", "ICICI Bank", "INE009A01021", "Infosys",
            "INE002A01018", "Reliance Industries", "INE062A01020", "State Bank of India",
            "INE467B01029", "Tata Consultancy Services");
    private static final Pattern FINANCIAL_CONTEXT = Pattern.compile(
            "(?i)\\b(shares?|stock|nse|bse|earnings|results?|profit|revenue|dividend|quarter|bank|order|contract|merger|acquisition)\\b");

    public List<Resolution> resolve(String headline) {
        if (headline == null || headline.isBlank()) return List.of();
        List<Resolution> results = new ArrayList<>();
        for (var item : NAMES.entrySet()) {
            String key = "NSE_EQ|" + item.getKey();
            Matcher name = literal(item.getValue()).matcher(headline);
            Matcher isin = literal(item.getKey()).matcher(headline);
            Matcher ticker = tickerPattern(item.getKey()).matcher(headline);
            if (name.find()) {
                results.add(new Resolution(key, name.group(), "CANONICAL_NAME", name.start(),
                        Quality.STRONG, Role.PRIMARY, false, VERSION));
            } else if (isin.find()) {
                results.add(new Resolution(key, isin.group(), "ISIN", isin.start(),
                        Quality.STRONG, Role.PRIMARY, false, VERSION));
            } else if (ticker.find()) {
                results.add(new Resolution(key, ticker.group(), "QUALIFIED_TICKER", ticker.start(),
                        Quality.STRONG, Role.PRIMARY, false, VERSION));
            }
        }
        // Short aliases require financial context and are still marked ambiguous unless
        // the full legal name, ISIN, or explicitly qualified exchange symbol is present.
        if (results.isEmpty()) {
            for (var item : Map.of("Reliance", "INE002A01018", "SBI", "INE062A01020",
                    "TCS", "INE467B01029").entrySet()) {
                Matcher match = literal(item.getKey()).matcher(headline);
                if (match.find()) results.add(new Resolution("NSE_EQ|" + item.getValue(), match.group(),
                        FINANCIAL_CONTEXT.matcher(headline).find() ? "AMBIGUOUS_ALIAS" : "UNQUALIFIED_ALIAS",
                        match.start(), Quality.AMBIGUOUS, Role.MENTIONED, true, VERSION));
            }
        }
        results.sort(Comparator.comparingInt(Resolution::offset));
        for (int i = 0; i < results.size(); i++) {
            Resolution r = results.get(i);
            Role role = r.ambiguous() ? Role.MENTIONED : i == 0 ? Role.PRIMARY : Role.SECONDARY;
            results.set(i, new Resolution(r.securityKey(), r.evidence(), r.method(), r.offset(),
                    r.quality(), role, r.ambiguous(), r.version()));
        }
        return List.copyOf(results);
    }

    public HistoricalNewsArticle.MatchQuality match(String securityKey, String headline) {
        return resolve(headline).stream().anyMatch(r -> r.securityKey().equals(securityKey)
                && !r.ambiguous() && r.quality() == Quality.STRONG)
                ? HistoricalNewsArticle.MatchQuality.COMPANY_NAME
                : HistoricalNewsArticle.MatchQuality.AMBIGUOUS;
    }

    private static Pattern literal(String value) {
        return Pattern.compile("(?i)(?<![\\p{L}\\p{N}])" + Pattern.quote(value) + "(?![\\p{L}\\p{N}])");
    }

    private static Pattern tickerPattern(String isin) {
        String symbol = switch (isin) {
            case "INE397D01024" -> "BHARTIARTL";
            case "INE040A01034" -> "HDFCBANK";
            case "INE090A01021" -> "ICICIBANK";
            case "INE009A01021" -> "INFY";
            case "INE002A01018" -> "RELIANCE";
            case "INE062A01020" -> "SBIN";
            default -> "TCS";
        };
        return Pattern.compile("(?i)\\b(?:NSE\\s*[:|-]\\s*" + symbol + "|" + symbol + "\\.NS)\\b");
    }

    public enum Quality { STRONG, AMBIGUOUS }
    public enum Role { PRIMARY, SECONDARY, MENTIONED }
    public record Resolution(String securityKey, String evidence, String method, int offset,
                             Quality quality, Role role, boolean ambiguous, String version) {}
}
