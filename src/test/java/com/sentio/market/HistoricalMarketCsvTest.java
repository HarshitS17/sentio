package com.sentio.market;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.nio.file.Files;
import static org.assertj.core.api.Assertions.*;
import static com.sentio.market.HistoricalMarketCsv.Type.*;

class HistoricalMarketCsvTest {
    static final Path INPUT = Path.of("research/fixtures/nse-import");
    static final String SOURCE = "FIXTURE_NSE_HISTORY";
    @TempDir Path tmp;

    static HistoricalMarketCsv.Batch parse(Path file, HistoricalMarketCsv.Type type) throws Exception {
        return new HistoricalMarketCsv().read(file,type,HistoricalImportPolicy.require(SOURCE,type,true));
    }

    @Test void parsesAllFormatsAndQuotedComma() throws Exception {
        var prices = parse(INPUT.resolve("prices.csv"),PRICE);
        assertThat(prices.rows()).hasSize(2);
        assertThat(prices.sha256()).isEqualTo(HistoricalMarketCsv.sha(Files.readAllBytes(INPUT.resolve("prices.csv"))));
        assertThat(parse(INPUT.resolve("actions.csv"),ACTION).rows().get(0).get("effective_date")).isEqualTo("2026-01-12");
        assertThat(parse(INPUT.resolve("disclosures.csv"),DISCLOSURE).rows().get(0).get("title")).contains(", ");
    }

    @ParameterizedTest
    @CsvSource({"110,95,OHLC","90,101,OHLC","INE002A01018,INE467B01029,ISIN","2026-01-05,2026-01-26,session",
            "2026-01-05,2026-01-04,session","2026-01-05,2025-01-06,calendar year","2026-01-05,2026-02-30,Invalid date",
            "SHARES,LOTS,SHARES","INR,USD,INR","100,0.0000001,decimal","100,NaN,decimal","100,0,positive",
            "100,=1+1,Unsafe","100,-1,Unsafe","SYNTHETIC,REAL,provenance","close,adj_close,header",
            "FIXTURE_NSE_HISTORY,NSE_RESULTS,Source"})
    void rejectsInvalidPrices(String old,String replacement,String diagnostic) throws Exception {
        Path file = tmp.resolve("bad.csv");
        Files.writeString(file,Files.readString(INPUT.resolve("prices.csv")).replace(old,replacement));
        assertThatThrownBy(() -> parse(file,PRICE)).hasMessageContaining(diagnostic);
    }

    @Test void checksSourceTimestampsAndDuplicates() throws Exception {
        String original = Files.readString(INPUT.resolve("prices.csv"));
        Path file = tmp.resolve("bad.csv");
        for (String clock : new String[]{"2026-01-05T09:00:00","2099-01-01T09:00:00Z","2026-01-04T09:00:00Z"}) {
            Files.writeString(file,original.replace(",1,,,2026",",1," + clock + ",,2026"));
            assertThatThrownBy(() -> parse(file,PRICE)).hasMessageContaining("CSV record 2");
        }
        Files.writeString(file, original + original.lines().skip(1).findFirst().orElseThrow()+"\n");
        assertThatThrownBy(() -> parse(file,PRICE)).hasMessageContaining("Duplicate");
    }

    @Test void rejectsPartialRatiosAndUnsafeContainers() throws Exception {
        Path file = tmp.resolve("bad.csv");
        Files.writeString(file,Files.readString(INPUT.resolve("actions.csv")).replace(",2,1,",",2,,"));
        assertThatThrownBy(() -> parse(file,ACTION)).hasMessageContaining("old_shares");
        Files.write(file,new byte[HistoricalMarketCsv.MAX_BYTES+1]);
        assertThatThrownBy(() -> parse(file,PRICE)).hasMessageContaining("exceeds");
        Path workbook = tmp.resolve("bomb.xlsx");
        Files.write(workbook,new byte[]{80,75,3,4});
        assertThatThrownBy(() -> parse(workbook,PRICE)).hasMessageContaining(".csv");
        Files.write(file,new byte[]{80,75,3,4});
        assertThatThrownBy(() -> parse(file,PRICE)).isInstanceOf(Exception.class);
    }

    @Test void sourcesAreClosedUnlessExplicitlyAuthorized() {
        for (boolean fixture : new boolean[]{true,false})
            assertThatThrownBy(() -> HistoricalImportPolicy.require("NSE_RESULTS",PRICE,fixture)).hasMessageContaining("DENIED");
        assertThatThrownBy(() -> HistoricalImportPolicy.require(SOURCE,PRICE,false)).hasMessageContaining("DENIED");
        assertThat(HistoricalImportPolicy.require(SOURCE,PRICE,true).permittedOperations()).doesNotContain("train");
    }
}
