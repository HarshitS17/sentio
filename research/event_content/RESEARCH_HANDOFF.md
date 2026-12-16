# Sentio corporate event research handoff

## Milestones

| Milestone | Checkpoint and finding |
|---|---|
| India-first research and ingestion safeguards | `096cbe5` preserved the research pipeline, source grants and append-only ledgers. Reviewed NSE inputs remain external. |
| US filing-presence pilot | `f674152` recorded the exploratory AAPL 2017 result. Filing presence lost to the constant baseline. |
| Structured SEC item experiment | `c68cc2aa14fae5ba3f09c72ffbce6feff46e7271` preserved the frozen 2008–2012 protocol, source checksums, aggregate results and tests. Item 9.01 contributed no typed events. The semantic model failed to improve on the price-only and filing-presence models. |
| Content-backed voting prototype and validation | Resolve the local checkpoint SHA with `git log -1 --format=%H -- research/event_content/RESEARCH_HANDOFF.md`. This milestone measures extraction only. |

## Review and freeze

Before reviewing new examples, the code review tightened checks against URLs with embedded credentials, oversized excerpt reads and alternate line separators. [Extractor hashes](EXTRACTOR.sha256) froze the Python extractor and its Java disclosure classifier helper before the new samples were opened. The 54 labels, expected phrase offsets and local manifest were hashed before scoring. The extractor stayed frozen after scoring. The existing six-example smoke set and SEC milestone remain available.

Evidence spans are half-open Unicode code-point offsets into the exact UTF-8 excerpt. Scoring checks source URL, locator, hash, full excerpt span, bounds and exact agreement with a manually marked outcome phrase. This validates excerpt evidence on emitted outcomes. The source locator ties the excerpt to the proposal. It does not imply byte offsets into the publisher’s HTML.

The extractor requires offset-aware receipt time and checks ordering against known provider times. All 54 evaluation rows preserve actual local excerpt receipt times. Exact acceptance and publication times were unverified for this panel and left null. The earlier smoke set separately records the Microsoft 2024 index acceptance time as acceptance. Local receipt is distinct from original dissemination, and event study or live point-in-time eligibility cannot be established from these clocks.

## Unseen evaluation

The set contains 54 units from 11 official EDGAR documents outside the six development excerpts. It contains 51 distinct outcomes, including 29 approved and 22 rejected, plus three controls with no definitive outcome. The controls are a preliminary result, an ambiguous preliminary frequency vote and a proxy agenda item. A separate conditional-authority example has documented approval of an adjournment option. The approval is the gold outcome even though exercising the authority was conditional.

Inputs were manually transcribed from publicly rendered SEC pages for bounded private factual review. No full documents were downloaded or retained. The sources, proposal locators, labels, excerpt hashes and evidence offsets are indexed in [the reviewed labels](UNSEEN_LABELS.json). The same reviewer assembled and scored the evaluation, with documents held out from development. The sample is neither double annotated nor representative of the wider population. The extraction set contains seven brief narrative excerpts, one conditional excerpt, two explicit result cells with the nearby percentage, 41 tally-only excerpts and three controls. Tally cells are real reported numbers, with order preserved and display separators normalized. The labels were read from their enclosing filing context. Those cases measure coverage when the model receives only the table excerpt, and they do not imply that every label was recoverable from that excerpt alone.

| Metric | Numerator / denominator | Result |
|---|---:|---:|
| Exact outcome precision | 5 / 5 emitted | 100% |
| Exact outcome recall | 5 / 51 expected | 9.80% |
| Abstention rate | 49 / 54 inputs | 90.74% |
| Coverage | 5 / 54 inputs | 9.26% |
| Evidence accuracy | 5 / 5 emitted | 100% |
| Correct abstention on controls | 3 / 3 controls | 100% |

The five correct outcomes came from seven brief narrative inputs. The missed outcomes were 41 tally-only inputs, both explicit result cells, two narrative inputs and the conditional authority. The observed precision covers five emitted cases. [Aggregate results](UNSEEN_RESULTS.json) preserve counts by format and abstention reason.

## Reproduce locally

From the repository root, with the ignored reviewed input bundle at `research/data/event_content/unseen/` and its original manifest intact:

```sh
shasum -a 256 -c research/event_content/EXTRACTOR.sha256
shasum -a 256 -c research/event_content/UNSEEN_INPUTS.sha256
mvn -o -q compile dependency:build-classpath -Dmdep.outputFile=target/operator.classpath
python3 -B research/event_content/score_vote_review.py \
  --java-classpath "target/classes:$(cat target/operator.classpath)" \
  > research/data/event_content/unseen/replay.json
cmp research/event_content/UNSEEN_RESULTS.json research/data/event_content/unseen/replay.json
python3 -B -m unittest discover -s research/event_content -v
python3 -B -m unittest discover -s research/us_fallback/tests -v
MAVEN_ARGS=-o python3 -B -m unittest discover -s research -v
mvn -o -q -Dtest=DisclosureTopicTest,NewsIntelligenceEvaluationTest test
```

The aggregate result reproduced byte-for-byte. All 6 prototype tests, 14 US research tests, 46 core research tests and 12 targeted Java tests passed. The Java run covered the existing headline classifier and NLP evaluation.

The exact replay depends on local excerpt bytes and the original receipt manifest, which stay outside Git. A fresh clone can run the deterministic fixture tests. It can review the official source locators and collect a new bundle separately without reusing these receipt timestamps.

## Blockers and next steps

The prototype assumes reviewed proposal boundaries and operator-attested permissions. It cannot parse complete disclosure tables, reconcile amendments or apply proposal-specific voting thresholds. Separate the next development corpus from this frozen evaluation. Prioritize declared outcome cells and table-to-proposal association before attempting threshold-based outcomes. Obtain an independent reviewer and reserve fresh filings for the revised extractor.

India remains the destination. Before evaluating real NSE/BSE text, obtain reviewed written source permission, issuer-to-security evidence and original provider timestamps. Extend the existing ledger only after the authorized workflow can preserve source provenance and database receipt. The US item and content research can continue offline with reviewed source inputs. This checkpoint contains no new price-prediction experiment.
