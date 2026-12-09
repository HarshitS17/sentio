package com.sentio.market;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Headline-only event labels; no price impact or numeric fact is inferred. */
@Component
public class FinancialEventClassifier {
    public static final String VERSION = "headline-rules-2";
    private static final List<Rule> RULES = List.of(
            rule(Category.EARNINGS_RESULTS, "\\b(?:quarterly|annual|q[1-4])\\s+(?:earnings|results)|\\b(?:reports?|announces?)\\s+(?:quarterly\\s+)?(?:earnings|results)"),
            rule(Category.REVENUE_GROWTH, "\\brevenue\\s+(?:rises?|grows?|increases?|jumps?)\\b"),
            rule(Category.PROFIT_WARNING, "\\bprofit warning\\b|\\bwarns?\\s+(?:of|on)\\s+(?:lower|falling)\\s+profit"),
            rule(Category.DIVIDEND_ANNOUNCEMENT, "\\bdividend\\b"),
            rule(Category.STOCK_SPLIT, "\\bstock split\\b|\\bsplits?\\s+(?:its\\s+)?shares\\b"),
            rule(Category.BONUS_ISSUE, "\\bbonus (?:issue|shares?)\\b"),
            rule(Category.MERGER_ACQUISITION, "\\b(?:merger|acquisition|acquires?|takeover)\\b"),
            rule(Category.DEMERGER, "\\bdemerger\\b|\\bspins? off\\b"),
            rule(Category.CONTRACT_ORDER, "\\b(?:wins?|secures?|awarded?)\\s+(?:a\\s+)?(?:major\\s+)?(?:contract|order)\\b"),
            rule(Category.REGULATORY_ACTION, "\\b(?:regulator|sebi|rbi)\\s+(?:investigates?|penalizes?|fines?|orders?)\\b|\\bfined\\s+by\\s+(?:sebi|rbi|regulator)\\b"),
            rule(Category.LEGAL_DISPUTE, "\\b(?:lawsuit|litigation|legal dispute|sues?)\\b"),
            rule(Category.MANAGEMENT_CHANGE, "\\b(?:appoints?|resigns?|steps down)\\s+(?:as\\s+)?(?:new\\s+)?(?:ceo|cfo|chair(?:man|person)?)\\b|\\b(?:ceo|cfo|chair(?:man|person)?)\\s+(?:resigns?|steps down)\\b"),
            rule(Category.FUNDRAISING, "\\b(?:raises? capital|fundraising|share sale)\\b"),
            rule(Category.DEBT_CREDIT_RATING, "\\b(?:credit rating|debt downgrade|rating upgrade)\\b"),
            rule(Category.PRODUCT_LAUNCH, "\\b(?:launches?|unveils?)\\s+(?:a\\s+)?(?:new\\s+)?product\\b"),
            rule(Category.OPERATIONS_DISRUPTION, "\\b(?:plant shutdown|operations? disrupted|factory fire)\\b"),
            rule(Category.ANALYST_RATING, "\\b(?:analysts?|brokerage)\\s+(?:upgrades?|downgrades?|rates?)\\b"),
            rule(Category.MACRO_SECTOR_EVENT, "\\b(?:inflation|interest rates?|sector-wide)\\b"));
    private static final Pattern NEGATED = Pattern.compile("(?i)\\b(?:no|not|denies?|denied|rules? out|calls? off)\\b");
    private static final Pattern RUMOR = Pattern.compile("(?i)\\b(?:rumou?r(?:ed|s)?|unconfirmed|speculation)\\b");
    private static final Pattern PLANNED = Pattern.compile("(?i)\\b(?:plans?|proposes?|may|could|considering|expects?|forecast)\\b");
    private static final Pattern COMPLETED = Pattern.compile("(?i)\\b(?:completes?|completed|closes?|closed|finalizes?|finalized)\\b");
    private static final Pattern CONFIRMED = Pattern.compile("(?i)\\b(?:announces?|reports?|confirms?|declares?)\\b");
    private static final Pattern CLAUSE_BREAK = Pattern.compile("(?i)(?:[,;]|\\b(?:and|but)\\b)");

    public List<Detection> classify(String headline, String articleId, String storyId,
                                    List<SecurityRelevance.Resolution> resolutions, Instant classifiedAt) {
        if (headline == null || classifiedAt == null) throw new IllegalArgumentException("Headline and clock required");
        List<String> securities = resolutions.stream().filter(r -> !r.ambiguous())
                .map(SecurityRelevance.Resolution::securityKey).distinct().toList();
        if (securities.isEmpty()) return List.of();
        List<Detection> out = new ArrayList<>();
        for (Rule rule : RULES) {
            Matcher match = rule.pattern.matcher(headline);
            if (!match.find()) continue;
            int start = 0;
            int end = headline.length();
            Matcher breaks = CLAUSE_BREAK.matcher(headline);
            while (breaks.find()) {
                if (breaks.end() <= match.start()) start = breaks.end();
                else if (breaks.start() >= match.end()) { end = breaks.start(); break; }
            }
            String clause = headline.substring(start, end);
            String prefix = headline.substring(start, match.start());
            if (NEGATED.matcher(prefix).find()) continue;
            Status status = RUMOR.matcher(clause).find() ? Status.RUMORED
                    : PLANNED.matcher(clause).find() ? Status.REPORTED
                    : CONFIRMED.matcher(clause).find() ? Status.CONFIRMED : Status.REPORTED;
            Phase phase = COMPLETED.matcher(clause).find() ? Phase.COMPLETED
                    : PLANNED.matcher(clause).find() ? Phase.PROPOSED : Phase.ANNOUNCED;
            List<String> associated = rule.category == Category.MERGER_ACQUISITION ? securities
                    : List.of(securities.get(0));
            out.add(new Detection(rule.category, associated, match.group(), match.start(), "HEADLINE",
                    articleId, storyId, VERSION, classifiedAt, status, phase, "RULE_MATCH"));
        }
        return List.copyOf(out);
    }

    public enum DisclosureType { EARNINGS, DIVIDEND, BOARD_MEETING, MANAGEMENT_CHANGE,
        MERGER_ACQUISITION, REGULATORY_ACTION, CAPITAL_RAISE, SHARE_BUYBACK,
        CORPORATE_ACTION, MATERIAL_CONTRACT, OTHER }

    /** A title topic, never a finding that a proposed action took effect. */
    public DisclosureType disclosureTopic(String title) {
        for (Rule rule : RULES) {
            var evidence = rule.pattern.matcher(title);
            if (!evidence.find() || NEGATED.matcher(title.substring(0, evidence.start())).find()) continue;
            DisclosureType topic = switch (rule.category) {
                case EARNINGS_RESULTS, REVENUE_GROWTH, PROFIT_WARNING -> DisclosureType.EARNINGS;
                case DIVIDEND_ANNOUNCEMENT -> DisclosureType.DIVIDEND;
                case STOCK_SPLIT, BONUS_ISSUE, DEMERGER -> DisclosureType.CORPORATE_ACTION;
                case MERGER_ACQUISITION -> DisclosureType.MERGER_ACQUISITION;
                case MANAGEMENT_CHANGE -> DisclosureType.MANAGEMENT_CHANGE;
                case REGULATORY_ACTION -> DisclosureType.REGULATORY_ACTION;
                case FUNDRAISING -> DisclosureType.CAPITAL_RAISE;
                case CONTRACT_ORDER -> DisclosureType.MATERIAL_CONTRACT;
                default -> DisclosureType.OTHER;
            };
            if (topic != DisclosureType.OTHER) return topic;
        }
        if (NEGATED.matcher(title).find()) return DisclosureType.OTHER;
        if (title.matches("(?is).*\\bfinancial results\\b.*")) return DisclosureType.EARNINGS;
        if (title.matches("(?is).*\\bbuy[ -]?back\\b.*")) return DisclosureType.SHARE_BUYBACK;
        if (title.matches("(?is).*\\bboard meeting\\b.*")) return DisclosureType.BOARD_MEETING;
        return DisclosureType.OTHER;
    }

    private static Rule rule(Category category, String regex) {
        return new Rule(category, Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
    }
    private record Rule(Category category, Pattern pattern) {}
    public enum Status { CONFIRMED, REPORTED, RUMORED, UNKNOWN }
    public enum Phase { ANNOUNCED, PROPOSED, COMPLETED, UNKNOWN }
    public enum Category { EARNINGS_RESULTS, REVENUE_GROWTH, PROFIT_WARNING, DIVIDEND_ANNOUNCEMENT,
        STOCK_SPLIT, BONUS_ISSUE, MERGER_ACQUISITION, DEMERGER, CONTRACT_ORDER, REGULATORY_ACTION,
        LEGAL_DISPUTE, MANAGEMENT_CHANGE, FUNDRAISING, DEBT_CREDIT_RATING, PRODUCT_LAUNCH,
        OPERATIONS_DISRUPTION, ANALYST_RATING, MACRO_SECTOR_EVENT, OTHER, UNKNOWN }
    public record Detection(Category category, List<String> securityKeys, String evidence, int offset,
                            String evidenceField, String articleId, String storyId, String classifierVersion,
                            Instant classifiedAt, Status status, Phase phase, String quality) {}
}
