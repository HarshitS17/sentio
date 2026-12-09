package com.sentio.market;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.repository.ProspectiveObservationStore;
import io.r2dbc.spi.ConnectionFactories;
import org.springframework.r2dbc.connection.R2dbcTransactionManager;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.*;

import static com.sentio.market.HistoricalMarketCsv.*;
import static com.sentio.market.ProspectiveObservation.Type.CORPORATE_ACTION;

/** Offline operator entry point. File metadata can narrow a grant but cannot create one. */
public final class HistoricalDatasetImport {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final DatabaseClient db;
    private final HistoricalImportPolicy policy;
    private final ProspectiveObservationStore store;
    private final CorporateEventIngestionService disclosures;

    HistoricalDatasetImport(DatabaseClient db, HistoricalImportPolicy policy) {
        this.db = db;
        this.policy = policy;
        var catalog = new NseSecurityCatalog();
        var keys = new HashMap<String,String>();
        for (String symbol : policy.symbols()) keys.put(catalog.find(symbol).orElseThrow().canonicalKey(),symbol);
        var types = EnumSet.noneOf(ProspectiveObservation.Type.class);
        if (policy.types().contains(Type.PRICE)) types.add(ProspectiveObservation.Type.PRICE);
        if (policy.types().contains(Type.ACTION) || policy.types().contains(Type.DISCLOSURE)) types.add(CORPORATE_ACTION);
        var grant = new ProspectiveSourcePermissions.Grant(policy.evidence(),policy.provenance(),types,keys);
        store = new ProspectiveObservationStore(db,new ProspectiveSourcePermissions(Map.of(policy.source(),grant)));
        disclosures = new CorporateEventIngestionService(catalog,policy.disclosureRegistry(),store,new FinancialEventClassifier(),db);
    }

    record Summary(String fileSha256,int inserted,int revised,int duplicates,int rejected) {}
    static String json(Object value) {
        try { return JSON.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    public static void main(String[] args) {
        int parsedRecords = 0;
        try {
            if ((args.length != 6 && args.length != 8) || !Set.of("validate","preview","import","replay").contains(args[0])
                    || !Set.of("fixture","real").contains(args[1]))
                throw new IllegalArgumentException("Usage: validate|preview|import|replay fixture|real SOURCE PRICE|ACTION|DISCLOSURE OPERATOR FILE.csv [ORIGINAL.csv MAPPING_REFERENCE]");
            var type = Type.valueOf(args[3]);
            var policy = HistoricalImportPolicy.require(args[2],type,args[1].equals("fixture"));
            checkOperator(args[4]);
            Path original = args.length == 8 ? Path.of(args[6]) : null;
            String mapping = args.length == 8 ? args[7] : "DIRECT_CANONICAL";
            Batch batch = new HistoricalMarketCsv().read(Path.of(args[5]),type,policy,original,mapping);
            parsedRecords = batch.rows().size();
            if (args[0].equals("preview")) batch.rows().stream().limit(10).forEach(r -> System.out.println(json(r.fields())));
            if (args[0].equals("preview") || args[0].equals("validate")) {
                System.out.println(json(Map.of("valid",batch.rows().size(),"fileSha256",batch.sha256(),
                        "originalSha256",batch.originalSha256(),"mapping",batch.mapping(),"persisted",0)));
                return;
            }
            var url = System.getenv("SENTIO_DISCLOSURE_DB_URL");
            if (url == null) throw new IllegalArgumentException("Set SENTIO_DISCLOSURE_DB_URL");
            DatabaseClient db;
            try {
                db = DatabaseClient.create(ConnectionFactories.get(url));
            } catch (RuntimeException invalidConnection) {
                throw new IllegalArgumentException("Invalid database connection configuration");
            }
            System.out.println(json(new HistoricalDatasetImport(db,policy).save(batch,args[4],args[0].equals("replay")).block()));
        } catch (Exception e) {
            // R2DBC connection exceptions can contain connection details.
            if (!(e instanceof IllegalArgumentException || e instanceof java.io.IOException)) {
                System.err.println(json(Map.of("status","UNCONFIRMED","error",e.getClass().getSimpleName(),
                        "next","Check database connectivity and replay the same file to verify its receipt")));
                System.exit(1);
                return;
            }
            String reason = e.getMessage();
            int rejected = parsedRecords;
            if (rejected == 0 && reason != null && reason.startsWith("CSV record ")) rejected = 1;
            System.err.println(json(Map.of("fileRejected",true,"inserted",0,"revised",0,"duplicates",0,
                    "rejected",rejected,"error",String.valueOf(reason))));
            System.exit(1);
        }
    }

    private static void checkOperator(String operator) {
        if (!operator.matches("[A-Za-z0-9][A-Za-z0-9_.@-]{0,79}")) throw new IllegalArgumentException("Invalid operator ID");
    }

    private Mono<Summary> save(Batch batch,String operator,boolean replayOnly) {
        checkOperator(operator);
        var tx = TransactionalOperator.create(new R2dbcTransactionManager(db.getConnectionFactory()));
        return db.sql("SELECT current_database() AS name, transaction_timestamp() AS cutoff")
                .map((r,m) -> Map.entry(r.get("name",String.class),r.get("cutoff",OffsetDateTime.class))).one()
                .flatMap(context -> {
                    if (policy.kind().equals("SYNTHETIC") && !context.getKey().startsWith("sentio_fixture_"))
                        return Mono.error(new IllegalArgumentException("Synthetic import requires a sentio_fixture_ database"));
                    for (Row row : batch.rows()) {
                        if (batch.type() == Type.PRICE && java.time.LocalDate.parse(row.get("trade_date")).isAfter(
                                context.getValue().atZoneSameInstant(NseExchangeCalendar.ZONE).toLocalDate()))
                            throw new IllegalArgumentException("CSV record " + row.number() + ": trade date ahead of database clock");
                        for (String key : List.of("published_at","corrected_at")) {
                            if (!row.get(key).isEmpty() && OffsetDateTime.parse(row.get(key)).isAfter(context.getValue()))
                                throw new IllegalArgumentException("CSV record " + row.number() + ": future " + key);
                        }
                    }
                    return db.sql("SELECT pg_advisory_xact_lock(511,hashtext(:source))").bind("source",policy.source())
                            .map((r,m) -> true).one();
                }).then(db.sql("SELECT row_count,original_sha256,mapping_ref FROM historical_import_files WHERE source_id=:source AND file_sha256=:sha")
                        .bind("source",policy.source()).bind("sha",batch.sha256()).map((r,m) -> {
                            if (!batch.originalSha256().equals(r.get("original_sha256",String.class)) ||
                                    !batch.mapping().equals(r.get("mapping_ref",String.class)))
                                throw new IllegalArgumentException("Conflicting original file or mapping for previously imported bytes");
                            return r.get("row_count",Integer.class);
                        }).one())
                .map(count -> new Summary(batch.sha256(),0,0,count,0))
                .switchIfEmpty(Mono.defer(() -> replayOnly
                        ? Mono.error(new IllegalArgumentException("Replay requires an existing source file"))
                        : importNew(batch,operator))).as(tx::transactional);
    }

    private Mono<Summary> importNew(Batch batch,String operator) {
        return Flux.fromIterable(batch.rows()).concatMap(row -> append(batch,row)
                .onErrorMap(IllegalArgumentException.class,e -> new IllegalArgumentException("CSV record " + row.number() + ": " + e.getMessage(),e)))
                .collectList().flatMap(outcomes -> db.sql("""
                        INSERT INTO historical_import_files(source_id,file_sha256,record_type,operator_id,policy,row_count,original_sha256,mapping_ref,validation)
                        VALUES(:source,:sha,:type,:operator,CAST(:policy AS jsonb),:count,:original,:mapping,CAST(:validation AS jsonb))
                        """).bind("source",policy.source()).bind("sha",batch.sha256()).bind("type",batch.type().name())
                        .bind("original",batch.originalSha256()).bind("mapping",batch.mapping()).bind("validation",json(validationEvidence()))
                        .bind("operator",operator).bind("policy",json(policy)).bind("count",batch.rows().size())
                        .fetch().rowsUpdated().thenReturn(new Summary(batch.sha256(),Collections.frequency(outcomes,"INSERTED"),
                                Collections.frequency(outcomes,"REVISED"),Collections.frequency(outcomes,"DUPLICATE"),0)));
    }
    record Previous(String id, int revision, boolean same, OffsetDateTime lastSourceTime) {}
    record Change(String id,String outcome) {}

    private Mono<String> append(Batch batch, Row row) {
        String payload = json(row.fields());
        return db.sql("""
                SELECT observation_id,revision,payload=CAST(:payload AS jsonb) AS same,
                       MAX(CAST(COALESCE(NULLIF(payload->>'corrected_at',''),NULLIF(payload->>'published_at','')) AS timestamptz)) OVER () AS last_time
                FROM historical_import_rows WHERE source_id=:source AND record_key=:key AND outcome<>'DUPLICATE'
                ORDER BY (revision=:revision) DESC, revision DESC LIMIT 1
                """).bind("payload",payload).bind("source",policy.source()).bind("key",row.key()).bind("revision",row.revision())
                .map((r,m) -> new Previous(r.get("observation_id",String.class),r.get("revision",Integer.class),
                        r.get("same",Boolean.class),r.get("last_time",OffsetDateTime.class))).one()
                .defaultIfEmpty(new Previous(null,0,false,null)).flatMap(prev -> {
                    if (prev.same()) return Mono.just(new Change(prev.id(),"DUPLICATE"));
                    if (row.revision()!=prev.revision()+1) throw new IllegalArgumentException("Conflicting or out-of-order revision");
                    if (prev.lastSourceTime()!=null && !row.get("corrected_at").isEmpty()
                            && !OffsetDateTime.parse(row.get("corrected_at")).isAfter(prev.lastSourceTime()))
                        throw new IllegalArgumentException("Correction must follow previous source time");
                    return observe(batch.type(),row,prev.id(),payload).map(id -> new Change(id,prev.id()==null?"INSERTED":"REVISED"));
                }).flatMap(change -> db.sql("""
                        INSERT INTO historical_import_rows(source_id,file_sha256,row_number,record_key,revision,observation_id,payload,outcome)
                        VALUES(:source,:sha,:line,:key,:revision,:id,CAST(:payload AS jsonb),:outcome)
                        """).bind("source",policy.source()).bind("sha",batch.sha256()).bind("line",row.number())
                        .bind("key",row.key()).bind("revision",row.revision()).bind("id",change.id())
                        .bind("payload",payload).bind("outcome",change.outcome()).fetch().rowsUpdated().thenReturn(change.outcome()));
    }
    private Mono<String> observe(Type type,Row row,String previous,String payload) {
        String pub = row.get("published_at").isEmpty() ? null : row.get("published_at");
        if (type == Type.DISCLOSURE) {
            return disclosures.ingest(disclosure(row.fields())).map(CorporateEventIngestionService.Receipt::observationId);
        }
        var time = pub == null ? null : OffsetDateTime.parse(pub);
        boolean price = type == Type.PRICE;
        var observation = new ProspectiveObservation(price ? ProspectiveObservation.Type.PRICE : CORPORATE_ACTION,
                row.securityKey(),row.get("symbol"),policy.source(),row.key(),policy.provenance(),
                time == null ? null : time.toInstant(),pub,time == null ? null : time.getOffset().getId(),
                price ? new BigDecimal(row.get("close")) : null,price ? "INR" : null,null,null,
                price ? null : row.get("action_type"),sha(payload.getBytes(StandardCharsets.UTF_8)),"historical-csv-1",
                previous,policy.provenance(),policy.evidence());
        return store.save(observation).thenReturn(ProspectiveObservationStore.id(observation));
    }
}
