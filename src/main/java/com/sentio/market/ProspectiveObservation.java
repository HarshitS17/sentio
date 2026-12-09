package com.sentio.market;

import java.math.BigDecimal;
import java.time.Instant;

/** One source record as observed now; storage clocks are assigned only by PostgreSQL. */
public record ProspectiveObservation(Type type, String securityKey, String ticker,
        String sourceId, String sourceRecordId, String sourceUrl, Instant sourceEventAt,
        String sourceTimestampText, String sourceTimezone, BigDecimal measurement,
        String measurementUnit, String headline, String publisher, String actionType,
        String rawSha256, String schemaVersion, String supersedesId,
        String provenanceRef, String permissionRef) {
    public enum Type { PRICE, NEWS, CORPORATE_ACTION }
}
