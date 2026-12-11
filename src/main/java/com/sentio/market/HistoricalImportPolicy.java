package com.sentio.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Trusted application resource, never read from operator-supplied data or a sidecar. */
record HistoricalImportPolicy(String source, String kind, String licenseStatus, String evidence,
        String provenance, String attribution, String retention, Set<String> permittedOperations,
        Set<String> symbols, Set<HistoricalMarketCsv.Type> types) {
    private static final Map<String, HistoricalImportPolicy> GRANTS = load();

    HistoricalImportPolicy {
        boolean validKind = switch (kind) {
            case "SYNTHETIC" -> source.startsWith("FIXTURE_") && licenseStatus.equals("SELF_CREATED_SYNTHETIC")
                    && retention.equals("DISPOSABLE_TEST_DATABASE");
            case "REAL" -> !source.startsWith("FIXTURE_") && licenseStatus.equals("VERIFIED_FOR_RESEARCH")
                    && retention.equals("LOCAL_APPEND_ONLY_ARCHIVE_PERMITTED");
            default -> false;
        };
        if (!validKind || !source.matches("[A-Z][A-Z0-9_]{1,79}") || evidence.isBlank() || attribution.isBlank()
                || !provenance.startsWith("https://") || symbols.isEmpty() || types.isEmpty()
                || !CorporateEventIngestionService.NAMES.keySet().containsAll(symbols))
            throw new IllegalArgumentException("Invalid reviewed historical import grant");
        symbols = Set.copyOf(symbols);
        types = Set.copyOf(types);
        permittedOperations = Set.copyOf(permittedOperations);
    }

    private static Map<String, HistoricalImportPolicy> load() {
        try (var input = HistoricalImportPolicy.class.getResourceAsStream("/market/historical-import-grants.json")) {
            if (input == null) throw new IllegalStateException("Historical import registry missing");
            var grants = new ObjectMapper().readValue(input,HistoricalImportPolicy[].class);
            return List.of(grants).stream().collect(Collectors.toUnmodifiableMap(HistoricalImportPolicy::source,Function.identity()));
        } catch (IOException e) {
            throw new IllegalStateException("Invalid historical import registry",e);
        }
    }

    CorporateEventSourceRegistry disclosureRegistry() {
        // Official disclosure grants also pass the M5.10 registry. Only fixtures get a local test grant.
        var registry = new CorporateEventSourceRegistry();
        if (kind.equals("SYNTHETIC")) {
            var family = new CorporateEventSourceRegistry.Source(source,provenance,null,"OFFLINE_FIXTURE",
                    evidence,Set.of(CorporateEventSourceRegistry.Use.COLLECT,
                    CorporateEventSourceRegistry.Use.RETAIN,CorporateEventSourceRegistry.Use.PROCESS),
                    symbols,provenance,attribution);
            registry = new CorporateEventSourceRegistry(Map.of(source,family));
        }
        return registry;
    }

    static HistoricalImportPolicy require(String source, HistoricalMarketCsv.Type type, boolean fixtureMode) {
        var policy = GRANTS.get(source);
        if (policy == null || (!fixtureMode && NseReference.synthetic()) || fixtureMode != policy.kind.equals("SYNTHETIC") || !policy.types.contains(type)
                || !policy.permittedOperations.containsAll(Set.of("archive", "read", "integrity_check", "file_checksum")))
            throw new IllegalArgumentException("DENIED: missing reviewed import grant for source and dataset type");
        return policy;
    }
}
