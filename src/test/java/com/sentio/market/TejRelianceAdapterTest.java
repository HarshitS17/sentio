package com.sentio.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TejRelianceAdapterTest {
    private final TejRelianceAdapter disabled = new TejRelianceAdapter(WebClient.create(), new ObjectMapper(), false);
    private static final Instant FETCHED = Instant.parse("2026-11-18T10:00:00Z");
    private static final String RAW = """
            {"data":[{"date":"2026-11-02","open":100,"high":102,"low":99,
            "close":100,"volume":1000}],"meta":{"exchange":"NSE","symbol":"RELIANCE"}}
            """;

    @Test
    void remainsDisabledWithoutEstablishedRights() {
        assertThatThrownBy(() -> disabled.fetch(LocalDate.parse("2026-11-01"),
                LocalDate.parse("2026-11-02"), "fixture-key").block())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("rights unverified");
    }

    @Test
    void parsesRawAdjustedAndActionsWithExplicitFactorAndRevisionTime() {
        var history = disabled.parse(RAW, adjusted("50", "0.5", "INE002A01018"),
                "{\"data\":[]}", FETCHED);
        assertThat(history.bars()).hasSize(1);
        var row = history.bars().get(0);
        assertThat(row.rawClose()).isEqualByComparingTo("100");
        assertThat(row.adjustedClose()).isEqualByComparingTo("50");
        assertThat(row.cumulativeFactor()).isEqualByComparingTo("0.5");
        assertThat(row.quality()).isEqualTo(TejRelianceAdapter.AdjustmentQuality.PROVIDER_REPORTED);
        assertThat(row.fetchedAt()).isEqualTo(FETCHED);
    }

    @Test
    void flagsDemergerMissingFactorAndHistoricalIdentity() {
        String demerger = """
                {"data":[{"exchange":"NSE","symbol":"RELIANCE","isin":"INE002A01018",
                "ex_date":"2026-11-03","type":"demerger","raw_subject":"Fixture demerger"}]}
                """;
        assertThat(disabled.parse(RAW, adjusted("100", "1", "INE002A01018"), demerger, FETCHED)
                .bars().get(0).quality())
                .isEqualTo(TejRelianceAdapter.AdjustmentQuality.AMBIGUOUS_CORPORATE_ACTION);
        assertThat(disabled.parse(RAW, "{\"data\":[]}", "{\"data\":[]}", FETCHED)
                .bars().get(0).quality())
                .isEqualTo(TejRelianceAdapter.AdjustmentQuality.MISSING_ADJUSTMENT);
        assertThat(disabled.parse(RAW, adjusted("50", "0.5", "INE002A01099"),
                "{\"data\":[]}", FETCHED).bars().get(0).quality())
                .isEqualTo(TejRelianceAdapter.AdjustmentQuality.HISTORICAL_ISIN_DIFFERS);
        assertThat(disabled.parse(RAW, adjusted("49", "0.5", "INE002A01018"),
                "{\"data\":[]}", FETCHED).bars().get(0).quality())
                .isEqualTo(TejRelianceAdapter.AdjustmentQuality.FACTOR_MISMATCH);
    }

    private static String adjusted(String close, String factor, String isin) {
        return "{\"data\":[{\"date\":\"2026-11-02\",\"adj_close\":" + close
                + ",\"adj_factor_cumulative\":" + factor + ",\"isin\":\"" + isin + "\"}]}";
    }
}
