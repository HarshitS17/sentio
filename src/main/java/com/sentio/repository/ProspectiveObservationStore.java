package com.sentio.repository;

import com.sentio.market.ProspectiveObservation;
import com.sentio.market.ProspectiveSourcePermissions;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Append-only capture, disabled until a reviewed source grant is installed. */
@Repository
@RequiredArgsConstructor
public class ProspectiveObservationStore {
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");
    private final DatabaseClient database;
    private final ProspectiveSourcePermissions permissions;

    public Mono<Boolean> save(ProspectiveObservation observation) {
        return Mono.defer(() -> {
            validate(observation);
            permissions.require(observation);
            String id = id(observation);
            var sql = database.sql("""
                INSERT INTO prospective_observations (observation_id,observation_type,security_key,ticker,
                    source_id,source_record_id,source_url,source_event_at,source_timestamp_text,
                    source_timezone,first_seen_at,ingested_at,measurement,measurement_unit,
                    headline,publisher,action_type,raw_sha256,schema_version,supersedes_id,
                    provenance_ref,permission_ref)
                VALUES (:id,:type,:security,:ticker,:source,:record,:url,:event,:timestamp,:timezone,
                    clock_timestamp(),clock_timestamp(),:measurement,:unit,:headline,:publisher,
                    :action,:hash,:version,:supersedes,:provenance,:permission)
                ON CONFLICT (observation_id) DO NOTHING
                """)
                    .bind("id", id).bind("type", observation.type().name())
                    .bind("security", observation.securityKey()).bind("ticker", observation.ticker())
                    .bind("source", observation.sourceId()).bind("record", observation.sourceRecordId())
                    .bind("url", observation.sourceUrl()).bind("hash", observation.rawSha256())
                    .bind("version", observation.schemaVersion())
                    .bind("provenance", observation.provenanceRef())
                    .bind("permission", observation.permissionRef());
            sql = nullable(sql, "event", observation.sourceEventAt() == null ? null
                    : observation.sourceEventAt().atOffset(ZoneOffset.UTC), OffsetDateTime.class);
            sql = nullable(sql, "timestamp", observation.sourceTimestampText(), String.class);
            sql = nullable(sql, "timezone", observation.sourceTimezone(), String.class);
            sql = nullable(sql, "measurement", observation.measurement(), java.math.BigDecimal.class);
            sql = nullable(sql, "unit", observation.measurementUnit(), String.class);
            sql = nullable(sql, "headline", observation.headline(), String.class);
            sql = nullable(sql, "publisher", observation.publisher(), String.class);
            sql = nullable(sql, "action", observation.actionType(), String.class);
            sql = nullable(sql, "supersedes", observation.supersedesId(), String.class);
            return sql.fetch().rowsUpdated().map(count -> count > 0);
        });
    }

    public Mono<Long> count() {
        return database.sql("SELECT count(*) AS n FROM prospective_observations")
                .map((row, meta) -> row.get("n", Long.class)).one();
    }

    /** Current revision ID for a stable upstream record, used only for append-only supersession. */
    public Mono<String> latestId(String sourceId, String sourceRecordId, ProspectiveObservation.Type type) {
        return database.sql("""
                SELECT observation_id FROM prospective_observations
                WHERE source_id=:source AND source_record_id=:record AND observation_type=:type
                ORDER BY ingested_at DESC, observation_id DESC LIMIT 1
                """).bind("source", sourceId).bind("record", sourceRecordId).bind("type", type.name())
                .map((row, meta) -> row.get("observation_id", String.class)).one();
    }

    public Mono<SourceHealth> health(String sourceId) {
        return database.sql("""
                SELECT count(*) AS n, max(ingested_at) AS latest
                FROM prospective_observations WHERE source_id=:source
                """).bind("source", sourceId)
                .map((row, meta) -> {
                    OffsetDateTime latest = row.get("latest", OffsetDateTime.class);
                    return new SourceHealth(row.get("n", Long.class),
                            latest == null ? null : latest.toInstant());
                }).one();
    }

    public record SourceHealth(long observationCount, Instant lastSuccessfulCollection) {}

    private static void validate(ProspectiveObservation row) {
        if (row == null || row.type() == null || blank(row.securityKey()) || blank(row.ticker())
                || blank(row.sourceId()) || blank(row.sourceRecordId()) || blank(row.sourceUrl())
                || blank(row.schemaVersion()) || blank(row.provenanceRef()) || blank(row.permissionRef())
                || row.rawSha256() == null || !SHA.matcher(row.rawSha256()).matches()
                || (row.sourceEventAt() == null) != (row.sourceTimestampText() == null)
                || (row.sourceEventAt() == null) != (row.sourceTimezone() == null))
            throw new IllegalArgumentException("Incomplete prospective observation provenance");
        if (row.type() == ProspectiveObservation.Type.PRICE
                && (row.measurement() == null || row.measurement().signum() <= 0
                    || blank(row.measurementUnit())))
            throw new IllegalArgumentException("Invalid prospective price");
        if (row.type() == ProspectiveObservation.Type.NEWS
                && (blank(row.headline()) || blank(row.publisher())))
            throw new IllegalArgumentException("Invalid prospective news metadata");
        if (row.type() == ProspectiveObservation.Type.CORPORATE_ACTION && blank(row.actionType()))
            throw new IllegalArgumentException("Invalid prospective corporate action");
        if (row.sourceEventAt() != null) {
            try {
                ZoneId zone = ZoneId.of(row.sourceTimezone());
                Instant normalized;
                try {
                    OffsetDateTime original;
                    try {
                        original = OffsetDateTime.parse(row.sourceTimestampText());
                    } catch (DateTimeParseException compact) {
                        original = OffsetDateTime.parse(row.sourceTimestampText(),
                                DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssX"));
                    }
                    if (!zone.getRules().isValidOffset(original.toLocalDateTime(), original.getOffset()))
                        throw new IllegalArgumentException("Source timezone disagrees with offset");
                    normalized = original.toInstant();
                } catch (DateTimeParseException noOffset) {
                    LocalDateTime local = LocalDateTime.parse(row.sourceTimestampText());
                    var offsets = zone.getRules().getValidOffsets(local);
                    if (offsets.size() != 1)
                        throw new IllegalArgumentException("Ambiguous source local timestamp");
                    normalized = local.toInstant(offsets.get(0));
                }
                if (!normalized.equals(row.sourceEventAt()))
                    throw new IllegalArgumentException("Source timestamp normalization mismatch");
            } catch (java.time.DateTimeException error) {
                throw new IllegalArgumentException("Invalid source timestamp or timezone", error);
            }
        }
    }

    private static boolean blank(String text) { return text == null || text.isBlank(); }

    public static String id(ProspectiveObservation row) {
        try {
            byte[] bytes = (row.sourceId() + "\n" + row.sourceRecordId() + "\n"
                    + row.type() + "\n" + row.rawSha256() + "\n" + row.securityKey()
                    + "\n" + row.ticker() + "\n" + row.sourceUrl() + "\n"
                    + row.sourceEventAt() + "\n" + row.measurement() + "\n"
                    + row.measurementUnit() + "\n" + row.headline() + "\n"
                    + row.publisher() + "\n" + row.actionType() + "\n"
                    + row.schemaVersion()).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static <T> DatabaseClient.GenericExecuteSpec nullable(DatabaseClient.GenericExecuteSpec sql,
            String key, T value, Class<T> type) {
        return value == null ? sql.bindNull(key, type) : sql.bind(key, value);
    }
}
