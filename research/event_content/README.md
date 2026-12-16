# Content-backed shareholder voting outcomes

The SEC semantic milestone is already committed as `c68cc2aa14fae5ba3f09c72ffbce6feff46e7271`. The checkpoint contains ten research files and preserves the [frozen protocol](../us_fallback/SEMANTIC_PROTOCOL.md), the [negative findings and reproduction notes](../us_fallback/SEMANTIC_RESULTS.md), and the aggregate reports. Its tree excludes raw provider inputs. This prototype performs disclosure extraction only.

## Input and evidence

An operator supplies a private JSON manifest and UTF-8 text excerpts in the same local directory. Each excerpt must cover a single item from a voting-results section. The manifest supplies `id`, `market`, `issuer`, `url`, `kind`, `locator`, `file`, `sha256`, `permission`, `permission_evidence`, `ingested_at`, and optional `published_at` and `accepted_at`. Save these under the ignored `research/data/` directory. Use one original URL and section, proposal number or letter, and clause location per excerpt. Record the real ingestion time when saving each excerpt. Keep an unknown clock null. The clock reported as SEC acceptance is a separate field from first public dissemination.

For the SEC path, the reviewed scope is private analysis of brief factual excerpts from the named EDGAR registrant. The permission field records the operator’s limited use. The loader verifies scope, URL, CIK, bytes and clock ordering. It does not independently verify legal rights or scrape filings. Access to a public page does not confer a bulk download or redistribution grant. Condensed whitespace and excerpt boundaries make this a reviewed text view. Evidence offsets point into the exact hashed local excerpt, while the URL and locator point back to the original.

The prototype recognizes explicit approval, ratification, rejection and defeat. It abstains on proxies, unqualified numbers, conditional or preliminary statements, and obvious multiple dispositions. It does not deduce passage from vote counts. Support for HTML tables, meeting-wide coverage, threshold calculations and cross-revision conflict detection requires separately evaluated extraction. Each output separates outcome, event type, materiality and polarity. Materiality stays unassessed and polarity stays unknown. The CLI reuses Sentio’s Java `FinancialEventClassifier.disclosureTopic` on the same text as a comparison. Typed vote outcomes come from the disclosure assertions.

For an NSE/BSE handoff, use the same excerpt shape with market `NSE` or `BSE`, a reviewed `<market>_EQ|<ISIN>` mapping, and kind `VOTING_RESULTS`. Supply `REVIEWED_LOCAL_EXCERPT_GRANT` with a reference to written collection, retention and processing permission. The prototype checks presence and shape only. The operator must verify actual permission and mapping against Sentio’s reviewed source and security records before use. No live India grant was established in this work. For future integration, carry the source file hash and revision, original exchange publication evidence, and PostgreSQL-authoritative receipt into the existing ledger before applying the research eligibility gate.

## Manual review

The labeled unit is one operator-selected clause, with one proxy clause as a negative control. The reviewer read the expressly declared outcomes on the official SEC pages and recorded labels before running the extractor. The same reviewer developed the prototype after seeing the wording, so the exercise is a smoke test and is not an independent estimate of accuracy.

| Review ID | Locator | Reviewed outcome | Extracted |
|---|---|---|---|
| msft-2024-4 | [Microsoft 2024 8-K, item 5.07, result 4](https://www.sec.gov/Archives/edgar/data/789019/000119312524275524/d865252d8k.htm) | Rejected | Rejected |
| msft-2024-5 | [Microsoft 2024 8-K, item 5.07, result 5](https://www.sec.gov/Archives/edgar/data/789019/000119312524275524/d865252d8k.htm) | Rejected | Rejected |
| msft-2021-3 | [Microsoft 2021 8-K, item 5.07, result 3](https://www.sec.gov/Archives/edgar/data/789019/000119312521343711/d205343d8k.htm) | Approved | Approved |
| msft-2021-5 | [Microsoft 2021 8-K, item 5.07, result 5](https://www.sec.gov/Archives/edgar/data/789019/000119312521343711/d205343d8k.htm) | Rejected | Rejected |
| att-2024-b | [AT&T 2024 8-K, item 5.07, result b](https://www.sec.gov/Archives/edgar/data/732712/000119312524137239/d804766d8k.htm) | Approved | Approved |
| msft-proxy-2024 | [Microsoft 2024 proxy, compensation agenda item](https://www.sec.gov/Archives/edgar/data/789019/000119312524242883/d858775ddef14a.htm) | No outcome | Abstained |

Five of five expected outcomes matched and one of one negative controls abstained. The headline classifier returned OTHER for all six. Direct scripted retrieval of the AT&T filing returned HTTP 403. The review used short excerpts from the publicly indexed filing pages, with no retries or full-body archives. The [Microsoft 2024 filing index](https://www.sec.gov/Archives/edgar/data/789019/000119312524275524/0001193125-24-275524-index.html) supplies its acceptance clock. This review established no exact publication clocks and left them null. The manually entered local inputs and full evidence report remain in ignored storage.

## Run locally

With the reviewed manifest in place, run from the repository root.

```sh
mvn -q compile dependency:build-classpath -Dmdep.outputFile=target/operator.classpath
python3 -B research/event_content/vote_extract.py research/data/event_content/manifest.json \
  --java-classpath "target/classes:$(cat target/operator.classpath)" \
  --review-labels research/event_content/REVIEWED_VOTES.json
python3 -B -m unittest discover -s research/event_content -v
```

Run the next independent assessment on complete, rights-reviewed disclosures from multiple issuers, with two reviewers and an explicit annotation policy for provisional results and amendments. The current evidence establishes neither full-document extraction quality nor any relationship with market returns.
