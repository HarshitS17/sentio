package com.sentio.market;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;

class DisclosureTopicTest {
    @ParameterizedTest
    @CsvSource({
        "Financial results for the half year,EARNINGS",
        "Interim dividend,DIVIDEND",
        "Outcome of Board Meeting,BOARD_MEETING",
        "CFO steps down,MANAGEMENT_CHANGE",
        "Merger scheme,MERGER_ACQUISITION",
        "SEBI fines company,REGULATORY_ACTION",
        "Share sale,CAPITAL_RAISE",
        "Board approves buy-back,SHARE_BUYBACK",
        "Bonus issue,CORPORATE_ACTION",
        "Company wins major contract,MATERIAL_CONTRACT",
        "No dividend proposed,OTHER"
    })
    void classifiesDisclosureTitles(String title, FinancialEventClassifier.DisclosureType expected) {
        assertThat(new FinancialEventClassifier().disclosureTopic(title)).isEqualTo(expected);
    }
}
