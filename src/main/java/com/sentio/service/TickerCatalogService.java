package com.sentio.service;

import com.sentio.config.AppProperties;
import com.sentio.model.TickerCatalogItem;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Validates request symbols against the configured ticker catalog. */
@Service
@RequiredArgsConstructor
public class TickerCatalogService {
    private static final Pattern VALID_SYMBOL = Pattern.compile("^[A-Z][A-Z0-9.-]{0,9}$");
    private final AppProperties appProperties;

    public String requireCanonical(String input) {
        if (input == null) throw TickerApiException.invalid();
        String ticker = input.trim().toUpperCase(Locale.ROOT);
        if (!VALID_SYMBOL.matcher(ticker).matches()) throw TickerApiException.invalid();
        if (!trackedSymbols().contains(ticker)) throw TickerApiException.untracked(ticker);
        return ticker;
    }

    public List<TickerCatalogItem> list() {
        return appProperties.getTickers().stream()
                .map(ticker -> new TickerCatalogItem(ticker, "TRACKED"))
                .toList();
    }

    private Set<String> trackedSymbols() {
        return Set.copyOf(appProperties.getTickers());
    }
}
