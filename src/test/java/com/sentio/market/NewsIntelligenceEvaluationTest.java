package com.sentio.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Held apart from rule development fixtures. All labels are original synthetic examples. */
class NewsIntelligenceEvaluationTest {
    private final SecurityRelevance resolver = new SecurityRelevance();
    private final FinancialEventClassifier classifier = new FinancialEventClassifier();

    @Test void measuresFrozenSyntheticHeadlineAndPairLabels() throws Exception {
        List<String[]> headlines = rows("/evaluation/news-headlines-v2.tsv", 6);
        List<String[]> pairs = rows("/evaluation/story-pairs-v2.tsv", 8);
        Counts security = new Counts();
        Counts event = new Counts();
        Counts duplicate = new Counts();
        Map<String, Counts> perCategory = new TreeMap<>();
        Map<String, Integer> categorySupport = new TreeMap<>();
        int ambiguousGold = 0, ambiguousFlagged = 0, statusCorrect = 0, statusCompared = 0;
        for (String[] item : headlines) {
            String headline = item[1];
            Set<String> goldSecurity = ids(item[2]);
            var resolutions = resolver.resolve(headline);
            Set<String> predictedSecurity = resolutions.stream().filter(r -> !r.ambiguous())
                    .map(SecurityRelevance.Resolution::securityKey).collect(Collectors.toSet());
            security.add(goldSecurity, predictedSecurity);
            if (Boolean.parseBoolean(item[3])) ambiguousGold++;
            if (resolutions.stream().anyMatch(SecurityRelevance.Resolution::ambiguous)) ambiguousFlagged++;
            Set<String> goldEvents = Arrays.stream(item[4].split(","))
                    .filter(s -> !s.isBlank()).flatMap(category -> goldSecurity.stream()
                            .map(key -> key + "|" + category)).collect(Collectors.toSet());
            var detections = classifier.classify(headline, item[0], item[0], resolutions,
                    Instant.parse("2026-11-19T00:00:00Z"));
            Set<String> predictedEvents = detections.stream().flatMap(d -> d.securityKeys().stream()
                    .map(key -> key + "|" + d.category())).collect(Collectors.toSet());
            event.add(goldEvents, predictedEvents);
            for (String category : Arrays.stream(item[4].split(",")).filter(s -> !s.isBlank()).toList()) {
                categorySupport.merge(category, goldSecurity.size(), Integer::sum);
            }
            Set<String> categories = new java.util.HashSet<>();
            goldEvents.forEach(value -> categories.add(value.substring(value.lastIndexOf('|') + 1)));
            predictedEvents.forEach(value -> categories.add(value.substring(value.lastIndexOf('|') + 1)));
            for (String category : categories) {
                perCategory.computeIfAbsent(category, ignored -> new Counts()).add(
                        goldEvents.stream().filter(s -> s.endsWith("|" + category)).collect(Collectors.toSet()),
                        predictedEvents.stream().filter(s -> s.endsWith("|" + category)).collect(Collectors.toSet()));
            }
            if (!item[5].isBlank()) {
                for (var detection : detections) {
                    if (goldEvents.stream().anyMatch(s -> s.endsWith("|" + detection.category()))) {
                        statusCompared++;
                        if (detection.status().name().equals(item[5])) statusCorrect++;
                    }
                }
            }
        }
        for (String[] item : pairs) {
            String a = StoryIdentity.storyId("NSE_EQ|" + item[1], item[2], LocalDate.parse(item[3]));
            String b = StoryIdentity.storyId("NSE_EQ|" + item[4], item[5], LocalDate.parse(item[6]));
            duplicate.addBinary(Boolean.parseBoolean(item[7]), a.equals(b));
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("dataset", "original synthetic, separately labeled; not real-world accuracy");
        report.put("headline_count", headlines.size());
        report.put("pair_count", pairs.size());
        report.put("ambiguous_gold_count", ambiguousGold);
        report.put("ambiguous_flagged_count", ambiguousFlagged);
        report.put("security", security.metrics());
        report.put("false_positive_security_association_rate",
                security.tp + security.fp == 0 ? null : (double) security.fp / (security.tp + security.fp));
        report.put("event", event.metrics());
        report.put("event_category_support", categorySupport);
        report.put("event_by_category", perCategory.entrySet().stream().collect(Collectors.toMap(
                Map.Entry::getKey, entry -> entry.getValue().metrics(), (a, b) -> a, TreeMap::new)));
        report.put("event_status", Map.of("compared", statusCompared, "correct", statusCorrect));
        report.put("story_duplicate_pairs", duplicate.metrics());
        Path output = Path.of("target/news-intelligence-evaluation.json");
        Files.createDirectories(output.getParent());
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
        System.out.println("Synthetic NLP evaluation: " + output.toAbsolutePath());
        assertThat(headlines).hasSize(26);
        assertThat(pairs).hasSize(12);
        assertThat(security.tp + security.fn).isGreaterThan(15);
        assertThat(event.tp + event.fn).isGreaterThan(15);
    }

    private static Set<String> ids(String csv) {
        return Arrays.stream(csv.split(",")).filter(s -> !s.isBlank())
                .map(s -> "NSE_EQ|" + s).collect(Collectors.toSet());
    }

    private static List<String[]> rows(String path, int width) throws Exception {
        List<String[]> out = new ArrayList<>();
        try (var input = NewsIntelligenceEvaluationTest.class.getResourceAsStream(path);
             var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            reader.readLine();
            for (String line; (line = reader.readLine()) != null;) {
                String[] values = line.split("\\t", -1);
                assertThat(values).hasSize(width);
                out.add(values);
            }
        }
        return out;
    }

    private static final class Counts {
        int tp, fp, fn, tn;
        void addBinary(boolean gold, boolean predicted) {
            if (gold && predicted) tp++;
            else if (!gold && predicted) fp++;
            else if (gold) fn++;
            else tn++;
        }
        void add(Set<String> gold, Set<String> predicted) {
            for (String value : predicted) { if (gold.contains(value)) tp++; else fp++; }
            for (String value : gold) if (!predicted.contains(value)) fn++;
        }
        Map<String, Object> metrics() {
            double precision = tp + fp == 0 ? 0 : (double) tp / (tp + fp);
            double recall = tp + fn == 0 ? 0 : (double) tp / (tp + fn);
            return Map.of("tp", tp, "fp", fp, "fn", fn, "tn", tn,
                    "precision", precision, "recall", recall,
                    "f1", precision + recall == 0 ? 0 : 2 * precision * recall / (precision + recall));
        }
    }
}
