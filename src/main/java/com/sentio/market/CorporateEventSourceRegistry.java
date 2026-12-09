package com.sentio.market;

import org.springframework.stereotype.Component;
import java.util.Map;
import java.util.Set;

/** Candidate official sources. Public visibility never implies a collection grant. */
@Component
public final class CorporateEventSourceRegistry {
    private final Map<String, Source> sources;

    public CorporateEventSourceRegistry() { this(Map.ofEntries(
        entry("NSE_ANNOUNCEMENTS", "https://www.nseindia.com/companies-listing/corporate-filings-announcements", null),
        entry("NSE_RESULTS", "https://www.nseindia.com/companies-listing/corporate-filings-financial-results", null),
        entry("NSE_ACTIONS", "https://www.nseindia.com/companies-listing/corporate-filings-actions", null),
        entry("SEBI_NOTICES", "https://www.sebi.gov.in/enforcement/orders.html", null),
        entry("RELIANCE_IR", "https://www.ril.com/investor/resource-center/corporate-announcements", "RELIANCE"),
        entry("TCS_IR", "https://www.tcs.com/who-we-are/investor-relations", "TCS"),
        entry("INFY_IR", "https://www.infosys.com/investors/reports-filings/exchange-filings.html", "INFY"),
        entry("HDFCBANK_IR", "https://www.hdfc.bank.in/about-us/stakeholders-information/disclosures", "HDFCBANK"),
        entry("ICICIBANK_IR", "https://www.icici.bank.in/about-us/disclosures-to-stock-exchanges", "ICICIBANK")
    )); }

    public CorporateEventSourceRegistry(Map<String, Source> sources) { this.sources = Map.copyOf(sources); }
    private static Map.Entry<String, Source> entry(String id, String url, String owner) {
        String evidence = id.startsWith("NSE_") ? "https://www.nseindia.in/static/nse-terms-of-use"
                : id.equals("SEBI_NOTICES") ? "https://www.sebi.gov.in/website-policy.html"
                : "No written retention or processing grant on file";
        return Map.entry(id, new Source(id, url, owner, "MANUAL_REVIEW_ONLY", evidence,
                Set.of(), Set.of(), url, owner != null ? CorporateEventIngestionService.NAMES.get(owner)
                        : id.startsWith("NSE_") ? "National Stock Exchange of India" : "Securities and Exchange Board of India"));
    }
    public Map<String, Source> sources() { return sources; }
    public java.util.List<String> displayableSources(String symbol) {
        return sources.values().stream()
                .filter(source -> source.uses().containsAll(IMPORT_USES)
                        && source.permittedSymbols().contains(symbol)
                        && source.uses().contains(Use.DISPLAY_IN_RESEARCH_API))
                .map(Source::id).toList();
    }
    public Source requireApproved(String id) {
        Source source = sources.get(id);
        if (source == null || (NseReference.synthetic() && !source.id().startsWith("FIXTURE_")) || !source.uses().containsAll(IMPORT_USES))
            throw new IllegalArgumentException("Corporate source rights for collection, retention or processing are unverified");
        return source;
    }
    public enum Use { COLLECT, RETAIN, PROCESS, RETAIN_CHECKSUM, DISPLAY_IN_RESEARCH_API }
    private static final Set<Use> IMPORT_USES = Set.of(Use.COLLECT, Use.RETAIN, Use.PROCESS);
    public record Source(String id, String officialUrl, String ownerSymbol, String mechanism,
                         String rightsEvidence, Set<Use> uses, Set<String> permittedSymbols,
                         String provenanceRef, String attribution) {
        public Source {
            uses = Set.copyOf(uses);
            permittedSymbols = Set.copyOf(permittedSymbols);
        }
    }
}
