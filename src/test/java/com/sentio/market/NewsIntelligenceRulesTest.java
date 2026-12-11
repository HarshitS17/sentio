package com.sentio.market;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class NewsIntelligenceRulesTest {
    private final SecurityRelevance resolver = new SecurityRelevance();
    private final FinancialEventClassifier events = new FinancialEventClassifier();
    private final Instant now = Instant.parse("2026-11-19T10:00:00Z");

    @Test void resolvesFullNamesAndMultipleCompanies() {
        var found = resolver.resolve("Reliance Industries acquires Infosys in proposed merger");
        assertThat(found).hasSize(2);
        assertThat(found.get(0).securityKey()).isEqualTo("NSE_EQ|INE002A01018");
        assertThat(found.get(0).role()).isEqualTo(SecurityRelevance.Role.PRIMARY);
        assertThat(found.get(1).role()).isEqualTo(SecurityRelevance.Role.SECONDARY);
        assertThat(found).allMatch(r -> !r.ambiguous());
    }

    @Test void keepsBrandsAndBareAliasesAmbiguous() {
        assertThat(resolver.resolve("Jio launches a new product")).isEmpty();
        assertThat(resolver.resolve("Reliance shares rise").get(0).ambiguous()).isTrue();
        assertThat(resolver.resolve("TCS exam results announced").get(0).ambiguous()).isTrue();
        assertThat(resolver.resolve("SBI research institute opens").get(0).ambiguous()).isTrue();
        assertThat(resolver.match("NSE_EQ|INE002A01018", "Jio launches product"))
                .isEqualTo(HistoricalNewsArticle.MatchQuality.AMBIGUOUS);
    }

    @Test void acceptsExplicitExchangeSymbolWithoutFalseTickerSubstring() {
        assertThat(resolver.resolve("NSE:TCS reports quarterly results")).hasSize(1);
        assertThat(resolver.resolve("ATCS reports results")).isEmpty();
        assertThat(resolver.resolve("RELIANCE of citizens discussed").get(0).ambiguous()).isTrue();
    }

    @Test void labelsMultipleEventsAndUncertaintyWithoutPricePrediction() {
        String headline = "Reliance Industries plans acquisition and announces dividend";
        var detections = events.classify(headline, "article", "story", resolver.resolve(headline), now);
        assertThat(detections).extracting(FinancialEventClassifier.Detection::category)
                .containsExactly(FinancialEventClassifier.Category.DIVIDEND_ANNOUNCEMENT,
                        FinancialEventClassifier.Category.MERGER_ACQUISITION);
        assertThat(detections.get(0).status()).isEqualTo(FinancialEventClassifier.Status.CONFIRMED);
        assertThat(detections.get(1).phase()).isEqualTo(FinancialEventClassifier.Phase.PROPOSED);
        assertThat(detections).allMatch(d -> d.classifiedAt().equals(now)
                && d.evidenceField().equals("HEADLINE"));
    }

    @Test void distinguishesRumorCompletionAndNegation() {
        String rumor = "Reliance Industries rumored acquisition";
        assertThat(events.classify(rumor, "a", "s", resolver.resolve(rumor), now).get(0).status())
                .isEqualTo(FinancialEventClassifier.Status.RUMORED);
        String done = "Reliance Industries completes acquisition";
        assertThat(events.classify(done, "a", "s", resolver.resolve(done), now).get(0).phase())
                .isEqualTo(FinancialEventClassifier.Phase.COMPLETED);
        String denied = "Reliance Industries denies acquisition";
        assertThat(events.classify(denied, "a", "s", resolver.resolve(denied), now)).isEmpty();
    }

    @Test void recognizesDistinctCorporateAndRegulatoryEvents() {
        var examples = java.util.Map.of(
                "HDFC Bank announces stock split", FinancialEventClassifier.Category.STOCK_SPLIT,
                "Infosys wins contract", FinancialEventClassifier.Category.CONTRACT_ORDER,
                "SEBI investigates ICICI Bank", FinancialEventClassifier.Category.REGULATORY_ACTION,
                "Bharti Airtel announces dividend", FinancialEventClassifier.Category.DIVIDEND_ANNOUNCEMENT,
                "State Bank of India announces bonus issue", FinancialEventClassifier.Category.BONUS_ISSUE,
                "Tata Consultancy Services warns of lower profit", FinancialEventClassifier.Category.PROFIT_WARNING);
        examples.forEach((headline, expected) -> assertThat(events.classify(headline, "a", "s",
                resolver.resolve(headline), now)).extracting(FinancialEventClassifier.Detection::category)
                .contains(expected));
    }

    @Test void rejectsCancelledActionAndRecognizesPostposedRegulatorAndManagement() {
        assertThat(events.classify("Reliance Industries calls off stock split", "a", "s",
                resolver.resolve("Reliance Industries calls off stock split"), now)).isEmpty();
        assertThat(events.classify("ICICI Bank fined by RBI", "a", "s",
                resolver.resolve("ICICI Bank fined by RBI"), now))
                .extracting(FinancialEventClassifier.Detection::category)
                .contains(FinancialEventClassifier.Category.REGULATORY_ACTION);
        assertThat(events.classify("Reliance Industries appoints new CEO", "a", "s",
                resolver.resolve("Reliance Industries appoints new CEO"), now))
                .extracting(FinancialEventClassifier.Detection::category)
                .contains(FinancialEventClassifier.Category.MANAGEMENT_CHANGE);
    }

    @Test void exactStoryAndUrlIdentityIgnoreTrackingButKeepDistinctEvents() {
        var date = LocalDate.parse("2026-11-19");
        String key = "NSE_EQ|INE002A01018";
        assertThat(StoryIdentity.storyId(key, "Reliance reports quarterly results!", date))
                .isEqualTo(StoryIdentity.storyId(key, "Reliance reports quarterly results", date));
        assertThat(StoryIdentity.storyId(key, "Reliance reports quarterly results", date))
                .isNotEqualTo(StoryIdentity.storyId(key, "Reliance reports quarterly dividend", date));
        assertThat(StoryIdentity.storyId(key, "Reliance reports quarterly results", date))
                .isNotEqualTo(StoryIdentity.storyId(key, "Reliance reports quarterly results", date.plusDays(90)));
        assertThat(StoryIdentity.canonicalUrl(URI.create("https://Example.com/news?utm_source=x&id=3#top")))
                .isEqualTo(StoryIdentity.canonicalUrl(URI.create("https://example.com/news?id=3&fbclid=y")));
    }
}
