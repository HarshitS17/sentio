package com.sentio.market;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class IndiaFirstIssuerMatcherTest {
    private final NseSecurityCatalog catalog = new NseSecurityCatalog();
    private final IndiaFirstIssuerMatcher matcher = new IndiaFirstIssuerMatcher(catalog, new SecurityRelevance());

    @Test void fivePrioritizedSecuritiesHaveReviewedNseEquityIdentifiers() {
        assertThat(matcher.enabled()).extracting(NseSecurityCatalog.NseSecurity::symbol)
                .containsExactly("RELIANCE", "TCS", "INFY", "HDFCBANK", "ICICIBANK");
        assertThat(matcher.enabled()).extracting(NseSecurityCatalog.NseSecurity::canonicalKey)
                .containsExactly("NSE_EQ|INE002A01018", "NSE_EQ|INE467B01029",
                        "NSE_EQ|INE009A01021", "NSE_EQ|INE040A01034", "NSE_EQ|INE090A01021");
        assertThat(matcher.enabled()).allMatch(item -> "EQ".equals(item.series())
                && NseSecurityCatalog.referenceSource().equals(item.sourceUrl()));
    }

    @Test void separateLabeledSyntheticEvaluationHasNoFalsePositiveAssociations() throws Exception {
        int tp = 0, fp = 0, fn = 0, tn = 0;
        Map<String, Integer> categories = new HashMap<>();
        try (var input = getClass().getResourceAsStream("/evaluation/india-news-m59.tsv");
             var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            assertThat(reader.readLine()).isEqualTo("expected\tcategory\theadline");
            for (String line; (line = reader.readLine()) != null;) {
                String[] fields = line.split("\t", 3);
                assertThat(fields).hasSize(3);
                categories.merge(fields[1], 1, Integer::sum);
                var match = matcher.match(fields[2]);
                String actual = match.accepted() ? match.security().symbol() : "NONE";
                if (actual.equals(fields[0])) {
                    if (actual.equals("NONE")) tn++; else tp++;
                } else if (actual.equals("NONE")) fn++;
                else fp++;
            }
        }
        assertThat(categories.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(26);
        assertThat(categories.get("alias_true")).isEqualTo(2);
        assertThat(tp).isEqualTo(10);
        assertThat(fp).isZero();
        assertThat(fn).isEqualTo(2);
        assertThat(tn).isEqualTo(14);
    }

    @Test void aliasesMultiCompanyNegationAndSubsidiariesRemainUnresolved() {
        assertThat(matcher.match("Reliance shares gain after earnings").reason())
                .isEqualTo("AMBIGUOUS_ALIAS");
        assertThat(matcher.match("TCS signs contract").reason()).isEqualTo("AMBIGUOUS_ALIAS");
        assertThat(matcher.match("Reliance Industries and TCS sign agreement").reason())
                .isEqualTo("MULTI_ISSUER_OR_ALIAS");
        assertThat(matcher.match("Infosys and HDFC Bank discuss partnership").reason())
                .isEqualTo("MULTI_ISSUER");
        assertThat(matcher.match("Infosys BPM wins contract").reason())
                .isEqualTo("SUBSIDIARY_OR_PRODUCT");
        assertThat(matcher.match("Not Reliance Industries but another group bought the asset").reason())
                .isEqualTo("NEGATED_ISSUER");
    }

    @Test void unverifiedIdentifierCannotBeEnabled() {
        NseSecurityCatalog incomplete = new NseSecurityCatalog() {
            @Override public Optional<NseSecurity> find(String symbol) {
                return "TCS".equals(symbol) ? Optional.empty() : super.find(symbol);
            }
        };
        var restricted = new IndiaFirstIssuerMatcher(incomplete, new SecurityRelevance());
        assertThat(restricted.enabled()).extracting(NseSecurityCatalog.NseSecurity::symbol)
                .doesNotContain("TCS");
        assertThat(restricted.match("Tata Consultancy Services reports earnings").reason())
                .isEqualTo("UNVERIFIED_IDENTIFIER");
    }
}
