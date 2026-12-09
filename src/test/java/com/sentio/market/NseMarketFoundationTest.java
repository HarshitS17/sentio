package com.sentio.market;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NseMarketFoundationTest {
    @Test
    void productionRequiresReviewedBytes(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
            throws java.io.IOException {
        for (var ref : NseReference.values()) {
            assertThatThrownBy(() -> ref.reviewed(directory)).hasMessageContaining("SENTIO_NSE_REFERENCE_DIR");
            String name = ref == NseReference.CATALOG ? "nse-pilot-2026-11-18.csv" : "nse-cm-sessions-2026.csv";
            String fixture = ref == NseReference.CATALOG ? "catalog.csv" : "calendar.csv";
            try (var input = getClass().getResourceAsStream("/synthetic-nse/" + fixture)) {
                java.nio.file.Files.copy(input, directory.resolve(name));
            }
            assertThatThrownBy(() -> ref.reviewed(directory)).hasMessageContaining("checksum");
        }
        if (NseReference.synthetic()) {
            var entry = new NseSecurityCatalog().find("TCS").orElseThrow();
            assertThat(entry.sourceUrl()).startsWith("fixture://");
            assertThat(entry.verifiedOn()).isNull();
            assertThat(HistoricalMarketCsv.validationEvidence()).containsEntry("reference_kind", "SYNTHETIC");
        }
    }

    @Test
    void pilotIdentifiersAreDistinctFromTrackedUsSymbols() {
        NseSecurityCatalog catalog = new NseSecurityCatalog();
        assertThat(catalog.pilot()).hasSize(7);
        assertThat(catalog.find("RELIANCE").orElseThrow().canonicalKey())
                .isEqualTo("NSE_EQ|INE002A01018");
        assertThat(catalog.find("TCS").orElseThrow().isin()).isEqualTo("INE467B01029");
        assertThat(catalog.find("AAPL")).isEmpty();
    }

    @Test
    void calendarSkipsWeekendsAndClosuresAndFlagsSpecialSession() {
        NseExchangeCalendar calendar = new NseExchangeCalendar();
        assertThat(calendar.status(LocalDate.parse("2026-01-26")))
                .isEqualTo(NseExchangeCalendar.SessionStatus.CLOSED);
        assertThat(calendar.nextConfirmedSession(LocalDate.parse("2026-01-23")))
                .isEqualTo(LocalDate.parse("2026-01-27"));
        assertThat(calendar.status(LocalDate.parse("2026-11-08")))
                .isEqualTo(NseExchangeCalendar.SessionStatus.SPECIAL);
        assertThat(calendar.nextConfirmedSession(LocalDate.parse("2026-11-07")))
                .isEqualTo(LocalDate.parse("2026-11-08"));
        assertThatThrownBy(() -> calendar.status(LocalDate.parse("2027-01-01")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void provenanceAndAdjustedBarsRejectImpossibleRecords() {
        Instant available = Instant.parse("2026-11-02T10:00:00Z");
        MarketDataProvenance provenance = new MarketDataProvenance("fixture", "fixture://bar",
                available, available, available.plusSeconds(1), MarketDataProvenance.Quality.PROVISIONAL);
        assertThatThrownBy(() -> new MarketDataProvenance("fixture", null, available,
                available, available.minusSeconds(1), MarketDataProvenance.Quality.VERIFIED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdjustedDailyBar("NSE_EQ|INE002A01018", LocalDate.parse("2026-11-02"),
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE,
                BigDecimal.ZERO, 1, "split-adjusted", AdjustedDailyBar.AdjustmentStatus.VERIFIED, provenance))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
