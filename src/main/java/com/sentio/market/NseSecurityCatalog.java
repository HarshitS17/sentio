package com.sentio.market;

import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Small research catalog verified against NSE's published NIFTY 50 list on 2026-11-18. */
@Component
public class NseSecurityCatalog {
    public static final String SOURCE = "https://nsearchives.nseindia.com/content/indices/ind_nifty50list.csv";
    public static final LocalDate VERIFIED_ON = LocalDate.of(2026, 11, 18);
    private final Map<String, NseSecurity> securities;

    static String referenceSource() {
        return NseReference.synthetic() ? "fixture://synthetic-nse/catalog" : SOURCE;
    }

    public NseSecurityCatalog() {
        Map<String, NseSecurity> loaded = new HashMap<>();
        try (var input = NseReference.CATALOG.open()) {
            try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                if (!"symbol,series,isin".equals(reader.readLine())) throw new IllegalStateException("Invalid NSE pilot header");
                for (String line; (line = reader.readLine()) != null;) {
                    String[] fields = line.split(",", -1);
                    if (fields.length != 3 || !fields[2].matches("IN[A-Z0-9]{10}")) {
                        throw new IllegalStateException("Invalid NSE pilot row");
                    }
                    NseSecurity security = new NseSecurity(fields[0], fields[1], fields[2],
                            NseReference.synthetic() ? null : VERIFIED_ON, referenceSource());
                    if (loaded.putIfAbsent(security.symbol(), security) != null) {
                        throw new IllegalStateException("Duplicate NSE symbol");
                    }
                }
            }
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Cannot read NSE pilot catalog", error);
        }
        securities = Map.copyOf(loaded);
    }

    public Optional<NseSecurity> find(String symbol) {
        return Optional.ofNullable(securities.get(symbol));
    }

    public Map<String, NseSecurity> pilot() {
        return securities;
    }

    public record NseSecurity(String symbol, String series, String isin, LocalDate verifiedOn, String sourceUrl) {
        public String canonicalKey() { return "NSE_EQ|" + isin; }
    }
}
