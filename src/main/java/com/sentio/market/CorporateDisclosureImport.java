package com.sentio.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.sentio.repository.ProspectiveObservationStore;
import io.r2dbc.spi.ConnectionFactories;
import org.springframework.r2dbc.core.DatabaseClient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Local operator command. Reads one JSON object per line and contacts only the configured DB. */
public final class CorporateDisclosureImport {
    public record Approval(String source, Set<String> symbols, String evidence) {}

    public static void main(String[] args) throws Exception {
        run(args, System.getenv("SENTIO_DISCLOSURE_DB_URL"));
    }

    static void run(String[] args, String databaseUrl) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: <reviewed-approval.json|--fixture> <records.jsonl>");
        var json = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        var catalog = new NseSecurityCatalog();
        boolean fixture = args[0].equals("--fixture");
        var approval = fixture ? new Approval("FIXTURE_RELIANCE", Set.of("RELIANCE"), "sentio-authored-fixture-v1")
                : json.readValue(Path.of(args[0]).toFile(), Approval.class);
        var source = fixture ? new CorporateEventSourceRegistry.Source(approval.source(),
                "https://fixture.invalid/disclosures", "RELIANCE","OFFLINE_FIXTURE",approval.evidence(),
                EnumSet.allOf(CorporateEventSourceRegistry.Use.class), Set.of("RELIANCE"),
                "https://fixture.invalid/disclosures","Sentio synthetic fixture")
                : new CorporateEventSourceRegistry().requireApproved(approval.source());
        if (approval.evidence()==null || approval.evidence().isBlank()
                || !approval.evidence().equals(source.rightsEvidence()))
            throw new IllegalArgumentException("Reviewed source family and rights evidence required");
        var mappings = new java.util.HashMap<String,String>();
        for (String symbol : approval.symbols()) {
            if (!source.permittedSymbols().contains(symbol) || !CorporateEventIngestionService.NAMES.containsKey(symbol) ||
                    source.ownerSymbol()!=null && !source.ownerSymbol().equals(symbol))
                throw new IllegalArgumentException("Invalid grant issuer");
            mappings.put(catalog.find(symbol).orElseThrow().canonicalKey(), symbol);
        }
        var rights = new ProspectiveSourcePermissions(Map.of(source.id(), new ProspectiveSourcePermissions.Grant(
                source.rightsEvidence(),source.provenanceRef(),Set.of(ProspectiveObservation.Type.CORPORATE_ACTION),mappings)));
        var database = DatabaseClient.create(ConnectionFactories.get(databaseUrl));
        var service = new CorporateEventIngestionService(catalog,new CorporateEventSourceRegistry(Map.of(source.id(),source)),
                new ProspectiveObservationStore(database,rights),new FinancialEventClassifier(),database);
        try (var lines = Files.newBufferedReader(Path.of(args[1]))) {
            for (String line; (line=lines.readLine())!=null;) {
                if (line.isBlank()) continue;
                var receipt = service.ingest(json.readValue(line, CorporateEventIngestionService.Disclosure.class)).block();
                System.out.println(receipt);
            }
        }
    }
}
