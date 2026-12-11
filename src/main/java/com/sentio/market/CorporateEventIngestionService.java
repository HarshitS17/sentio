package com.sentio.market;

import com.sentio.repository.ProspectiveObservationStore;
import org.springframework.r2dbc.connection.R2dbcTransactionManager;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Map;

import static com.sentio.market.ProspectiveObservation.Type.CORPORATE_ACTION;
import static com.sentio.market.CorporateEventSourceRegistry.Use.DISPLAY_IN_RESEARCH_API;
import static com.sentio.market.CorporateEventSourceRegistry.Use.RETAIN_CHECKSUM;

@Service
public class CorporateEventIngestionService {
    public static final Map<String,String> NAMES = Map.of("RELIANCE","Reliance Industries Limited",
            "TCS","Tata Consultancy Services Limited","INFY","Infosys Limited",
            "HDFCBANK","HDFC Bank Limited","ICICIBANK","ICICI Bank Limited");
    private static final String VERSION = FinancialEventClassifier.VERSION + "/disclosure-1";
    private final Map<String, NseSecurityCatalog.NseSecurity> securities;
    private final CorporateEventSourceRegistry registry;
    private final ProspectiveObservationStore store;
    private final FinancialEventClassifier classifier;
    private final DatabaseClient db;
    private final TransactionalOperator transaction;

    public CorporateEventIngestionService(NseSecurityCatalog catalog, CorporateEventSourceRegistry registry,
            ProspectiveObservationStore store, FinancialEventClassifier classifier, DatabaseClient db) {
        this.securities = new IndiaFirstIssuerMatcher(catalog, new SecurityRelevance()).enabled().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(NseSecurityCatalog.NseSecurity::symbol, s -> s));
        this.registry = registry;
        this.store = store;
        this.classifier = classifier;
        this.db = db;
        transaction = TransactionalOperator.create(new R2dbcTransactionManager(db.getConnectionFactory()));
    }

    /** Input is metadata reviewed by the operator. It cannot supply receipt clocks or rights. */
    public record Disclosure(String source, String documentId, String documentUrl, String symbol,
            String isin, String title, FinancialEventClassifier.DisclosureType category,
            String publishedAt, String contentSha256, String sourceRevision) {}
    public record Receipt(String observationId, boolean inserted) {}

    public Mono<Receipt> ingest(Disclosure d) {
        return Mono.defer(() -> {
            var source = registry.requireApproved(d.source());
            String symbol = source.ownerSymbol() == null ? d.symbol() : source.ownerSymbol();
            if (symbol == null || !NAMES.containsKey(symbol) || d.symbol() != null && !symbol.equals(d.symbol()))
                throw new IllegalArgumentException("Missing or conflicting issuer mapping");
            if (!source.permittedSymbols().contains(symbol))
                throw new IllegalArgumentException("Issuer outside reviewed source grant");
            var security = securities.get(symbol);
            if (security == null) throw new IllegalArgumentException("Unverified pilot catalog mapping");
            if ((source.ownerSymbol() == null || d.isin() != null) && !security.isin().equals(d.isin()))
                throw new IllegalArgumentException("Explicit verified ISIN required");
            validateDocument(d, source);
            var publication = d.publishedAt() == null ? null : OffsetDateTime.parse(d.publishedAt());
            String key = security.isin() + "/" + d.documentId();
            String classification = classifier.disclosureTopic(d.title()).name();
            String basis = d.category() == null ? "TITLE_RULES" : "REVIEWED_CATEGORY";
            String category = d.category() == null ? classification : d.category().name();
            String kind = source.id().startsWith("FIXTURE_") ? "SYNTHETIC" : "OFFICIAL";
            String digest = hash(String.join("\n", key, d.title(), category, basis, classification, VERSION,
                    d.documentUrl(), String.valueOf(d.publishedAt()), String.valueOf(d.contentSha256()),
                    source.provenanceRef(), source.rightsEvidence(), kind, source.attribution(),
                    String.valueOf(source.uses().contains(DISPLAY_IN_RESEARCH_API)),
                    d.sourceRevision() == null ? "" : d.sourceRevision()));
            // Serialize revisions of one upstream document, including simultaneous first imports.
            return db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                    .bind("key", source.id() + "/" + key).map((r,m) -> true).one()
                    .then(store.latestId(source.id(), key, CORPORATE_ACTION)).defaultIfEmpty("")
                    .flatMap(previous -> {
                        var observation = new ProspectiveObservation(CORPORATE_ACTION, security.canonicalKey(),
                                symbol, source.id(), key, d.documentUrl(), publication == null ? null : publication.toInstant(),
                                d.publishedAt(), publication == null ? null : publication.getOffset().getId(),
                                null,null,null,null,classification,digest,"disclosure-1",
                                previous.isEmpty() ? null : previous, source.provenanceRef(), source.rightsEvidence());
                        String id = ProspectiveObservationStore.id(observation);
                        return store.save(observation).flatMap(inserted -> {
                            if (!inserted) return Mono.just(new Receipt(id,false));
                            var sql = db.sql("""
                                INSERT INTO corporate_disclosure_details
                                (observation_id, document_identifier, issuer_name, event_title, event_category,
                                 classification_version, classification_basis, provenance_kind, content_sha256,
                                 source_revision, attribution, display_permitted)
                                VALUES (:id,:doc,:issuer,:title,:category,:version,:basis,:kind,:checksum,
                                        :revision,:attribution,:display)
                                """).bind("id",id).bind("doc",d.documentId()).bind("issuer",NAMES.get(symbol))
                                    .bind("title",d.title()).bind("category",category).bind("version",VERSION)
                                    .bind("basis",basis)
                                    .bind("kind",kind).bind("attribution",source.attribution())
                                    .bind("display",source.uses().contains(DISPLAY_IN_RESEARCH_API));
                            sql = d.sourceRevision() == null ? sql.bindNull("revision", String.class)
                                    : sql.bind("revision", d.sourceRevision());
                            sql = d.contentSha256()==null ? sql.bindNull("checksum",String.class)
                                    : sql.bind("checksum",d.contentSha256());
                            return sql.fetch().rowsUpdated().thenReturn(new Receipt(id,true));
                        });
                    }).as(transaction::transactional);
        });
    }

    static void validateDocument(Disclosure d, CorporateEventSourceRegistry.Source source) {
        if (d.contentSha256()!=null && !source.uses().contains(RETAIN_CHECKSUM))
            throw new IllegalArgumentException("Document checksum retention is unapproved");
        URI doc = URI.create(d.documentUrl());
        String host = URI.create(source.officialUrl()).getHost();
        boolean approvedHost = host.equalsIgnoreCase(doc.getHost()) ||
                source.id().startsWith("NSE_") && "nsearchives.nseindia.com".equalsIgnoreCase(doc.getHost());
        if (!approvedHost || !"https".equals(doc.getScheme()) || doc.getUserInfo()!=null ||
                doc.getPort()!=-1 || doc.getPath().length()<2 || doc.getFragment()!=null)
            throw new IllegalArgumentException("Invalid original document URL");
        if (d.documentId()==null || !d.documentId().matches("[A-Za-z0-9._/-]{1,180}") ||
                d.sourceRevision()!=null && !d.sourceRevision().matches("[A-Za-z0-9._/-]{1,180}") ||
                d.title()==null || d.title().isBlank() || d.title().length()>1000 ||
                d.title().chars().anyMatch(Character::isISOControl) ||
                d.contentSha256()!=null && !d.contentSha256().matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid disclosure metadata");
    }

    private static String hash(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
