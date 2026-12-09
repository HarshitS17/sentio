package com.sentio.controller;

import com.sentio.market.CorporateEventIngestionService;
import com.sentio.market.CorporateEventSourceRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import java.time.Instant;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class CorporateEventController {
    private final DatabaseClient database;
    private final CorporateEventSourceRegistry registry;

    /** Revision history visible by the supplied cutoff. Each revision has its own receipt clock. */
    @GetMapping("/api/research/corporate-events")
    public Flux<Map<String,Object>> events(@RequestParam String symbol,
            @RequestParam(defaultValue="25") int limit, @RequestParam(defaultValue="0") int offset,
            @RequestParam(defaultValue="false") boolean fixtures, @RequestParam(required=false) Instant asOf) {
        if (!CorporateEventIngestionService.NAMES.containsKey(symbol) || limit<1 || limit>100 ||
                offset<0 || offset>10000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid pilot symbol or pagination");
        var visibleSources = registry.displayableSources(symbol);
        if (!fixtures && visibleSources.isEmpty()) return Flux.empty();
        String sourceFilter = fixtures ? "" : " AND p.source_id IN (:sources) ";
        var query = database.sql("""
            SELECT p.observation_id AS id,p.ticker AS symbol,p.security_key,d.issuer_name AS issuer,
              split_part(p.security_key,'|',2) AS isin,d.attribution,d.source_revision,
              d.event_title AS title,d.event_category AS event_type,p.action_type AS classification,
              d.classification_basis,d.classification_version,p.source_id AS source,p.source_url,
              d.document_identifier,p.source_event_at AS published_at,
              CASE WHEN p.source_event_at IS NULL THEN 'UNKNOWN' ELSE 'SOURCE_SUPPLIED' END AS timestamp_confidence,
              p.first_seen_at,p.ingested_at,p.provenance_ref,p.permission_ref,p.supersedes_id,d.provenance_kind
            FROM prospective_observations p JOIN corporate_disclosure_details d USING (observation_id)
            WHERE p.ticker=:symbol AND d.display_permitted AND d.provenance_kind=:kind
              AND p.ingested_at <= COALESCE(CAST(:cutoff AS timestamptz),statement_timestamp())
            """ + sourceFilter + " ORDER BY p.ingested_at DESC,p.observation_id DESC LIMIT :limit OFFSET :offset")
                .bind("kind",fixtures ? "SYNTHETIC" : "OFFICIAL").bind("symbol",symbol)
                .bind("limit",limit).bind("offset",offset);
        if (!fixtures) query = query.bind("sources", visibleSources);
        query = asOf == null ? query.bindNull("cutoff", java.time.OffsetDateTime.class)
                : query.bind("cutoff", asOf.atOffset(java.time.ZoneOffset.UTC));
        return query.fetch().all();
    }
}
