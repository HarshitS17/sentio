# M5.10 — Indian corporate disclosures

## What can enter the ledger

An operator supplies disclosure metadata as JSON Lines. The importer reads local records sequentially and contacts the configured PostgreSQL database. Each line commits independently and returns an observation ID and an inserted flag. Replaying a completed line returns the same ID. An adapter with independently approved access can call the same service with a validated Disclosure record.

The five supported NSE EQ pairs are RELIANCE / INE002A01018, TCS / INE467B01029, INFY / INE009A01021, HDFCBANK / INE040A01034, and ICICIBANK / INE090A01021. The service checks the reviewed catalog. An issuer-owned source supplies the issuer identity, so a title such as “Outcome of Board Meeting” needs no ticker. The original HTTPS document host must match the approved source or its explicitly supported NSE archive. Exchange and regulator inputs require both the reviewed ticker and its exact ISIN. The operator is responsible for checking those fields against the document. The service does not authenticate a remote document from its URL. Third-party news retains the existing headline matcher.

## Source rights audit

The registry lists all nine families for manual review. Their permitted issuer sets and approved uses are empty. Source credits identify the exchange, regulator or issuer and the original filing. NSE's website terms restrict electronic storage and systematic collection. SEBI requests prior permission for reproduction and reserves third-party rights. For company investor sites we have identified the disclosure locations and have no affirmative storage and processing grant on file. [NSE terms](https://www.nseindia.in/static/nse-terms-of-use) · [SEBI website policy](https://www.sebi.gov.in/website-policy.html)

| Candidate source | Accepted issuer evidence after rights approval |
| --- | --- |
| [NSE announcements](https://www.nseindia.com/companies-listing/corporate-filings-announcements) | Filing symbol and ISIN |
| [NSE financial results](https://www.nseindia.com/companies-listing/corporate-filings-financial-results) | Filing symbol and ISIN |
| [NSE corporate actions](https://www.nseindia.com/companies-listing/corporate-filings-actions) | Filing symbol and ISIN |
| [SEBI enforcement orders](https://www.sebi.gov.in/enforcement/orders.html) | Explicit listed-equity symbol and ISIN |
| [Reliance corporate announcements](https://www.ril.com/investor/resource-center/corporate-announcements) | RELIANCE source ownership |
| [TCS investor relations](https://www.tcs.com/who-we-are/investor-relations) | TCS source ownership |
| [Infosys exchange filings](https://www.infosys.com/investors/reports-filings/exchange-filings.html) | INFY source ownership |
| [HDFC Bank disclosures](https://www.hdfc.bank.in/about-us/stakeholders-information/disclosures) | HDFCBANK source ownership |
| [ICICI Bank exchange disclosures](https://www.icici.bank.in/about-us/disclosures-to-stock-exchanges) | ICICIBANK source ownership |

## Genuine event evidence, held outside PostgreSQL

Reliance Industries Limited (RELIANCE, equity ISIN INE002A01018) reported that its board approved unaudited consolidated second-quarter results on **30 October 2026**. The quarter ended 30 September 2026. The filing records a board meeting ending at 19:25. The original publication timestamp is unknown. The source family is NSE_RESULTS and the document identifier is the archive filename below. The reviewed category is EARNINGS. No permitted content digest or Sentio event receipt exists for this record. This review used the public filing as evidence. Genuine database imports total **zero**. [Original NSE IndAS filing](https://nsearchives.nseindia.com/corporate/ixbrl/INTEGRATED_FILING_INDAS_207709_30102026213255_iXBRL_WEB.html)

| Reviewed metadata field | Value |
| --- | --- |
| Filing title as displayed | Integrated Filing — IndAS |
| Original document identifier | `INTEGRATED_FILING_INDAS_207709_30102026213255_iXBRL_WEB.html` |
| Source publication time / confidence | Unknown / UNKNOWN |
| Source grant | Absent for collection, retention and algorithmic processing |
| Sentio first-seen time, ingestion time and observation ID | Unassigned |

## Operator import

Use a database with V1–V9 applied. Set SENTIO_DISCLOSURE_DB_URL to its R2DBC PostgreSQL connection URL using local secret management. The fixture command is intended for an isolated research database. From the project root:

```sh
mvn -q compile dependency:build-classpath -Dmdep.outputFile=target/operator.classpath
java -cp "target/classes:$(cat target/operator.classpath)" com.sentio.market.CorporateDisclosureImport \
  --fixture research/fixtures/corporate-events/reliance.synthetic.jsonl
```

Each JSON object requires source, documentId, documentUrl and title. Optional fields are symbol, isin, category, publishedAt (ISO time with explicit offset), sourceRevision (an explicit upstream revision identifier), and contentSha256 (permitted document digest). Omit unknown times. Symbol and ISIN become mandatory for exchange and regulator filings. The fixture flag recognizes only the reserved fixture source and fixture.invalid document host. Input records cannot set provenance kind, rights, observation IDs or ingestion clocks.

Once a source is independently approved in the registry, the first CLI argument can name a local JSON file with source, symbols (array), and evidence (the exact reviewed rights reference). The registry fixes the issuer scope and allowed uses. The local file can narrow that scope. Import requires collection, retention and processing permissions. A document checksum and display through the existing read API each require a separate permission. An agreement with a mandatory deletion date requires a retention solution compatible with the append-only ledger before import.

## Ledger and research interface

V8's corporate-action shape requires a null headline. V9 attaches immutable disclosure fields to the existing V8 observation by primary/foreign key. V8 continues to own source identity, permissions, document revision links and database clocks. A transaction serializes updates for each source/issuer/document, commits the V8 row and its details together, and preserves older revisions. V8's digest covers metadata. The optional document checksum is a separate field. An upstream revision identifier distinguishes a later restoration of identical content from a replay. Without such an identifier, identical metadata counts as replay. Supersession follows receipt order. It does not establish an upstream correction chronology when the source supplies none.

The GET endpoint at `/api/research/corporate-events?symbol=RELIANCE` returns official disclosure revisions, most recently received first. It reports the event type, rules-derived title classification, version, issuer, ISIN, original URL, attribution, publication time, first-seen and ingestion times, source rights and provenance. The query checks display permission at receipt and current source approval for the requested issuer. Optional limit (1–100), offset (0–10,000) and asOf (ISO instant) bound the query. Reuse the same asOf across pages. The explicit fixtures=true view selects only displayable synthetic rows. The Research scope dashboard shows the latest ten official revisions for the selected issuer and distinguishes an empty result from an API error. The endpoint follows the existing read API access model. The backend has no separate research-user authentication layer.

The classifier reuses the existing financial headline rules, adds disclosure title topics such as board meetings and buybacks, and falls back to OTHER. A title topic identifies the subject of a disclosure. Whether a transaction closed or a board approved a particular resolution requires the source record. Classifier output is retained with the revision available at database receipt. The API uses that receipt cutoff for historical views. The six-model exporter consumes its existing research revisions only. No joint news/price dataset qualifies on the basis of these disclosures.

For the official application process and a draft requesting the necessary data and rights, see [NSE academic data request](NSE_ACADEMIC_DATA_REQUEST.md).

## Verification in the isolated PostgreSQL database

| Check | Observed result |
| --- | --- |
| Synthetic persistence | A direct join on the V8 ledger and V9 details found **six revisions** for three source/issuer/document identities. Five allowed fixture display. One exchange fixture had local processing permission only. |
| JSONL operator path | Importing the two-line fixture twice produced two insertions and two duplicate receipts. Both revisions retained an unknown publication time. |
| Corrections and clocks | An explicit third revision restored the original title and exact replay returned its existing ID. PostgreSQL rejected an attempted detail update. The first dated fixture had a 2020 source time and equal database-generated receipt and ingestion times. A 2021 cutoff returned zero rows. |
| Identity and grants | The issuer-owned “Outcome of Board Meeting” matched RELIANCE. A third-party URL, a mismatched ISIN, a missing grant, an issuer outside the reviewed grant, a missing processing permission and an unapproved checksum each failed before a durable write. |
| Read interface | API checks covered issuer filtering, revision ordering, pagination, request limits, synthetic separation and display restrictions. The browser test exercised issuer switching, unknown publication time, an empty collection and a service error. |
| Classification | Deterministic title cases exercise all 11 disclosure categories, including OTHER for a negated dividend. These are regression cases. Field accuracy on genuine filings remains unmeasured. |

The temporary database contained synthetic records only. The genuine Reliance filing remains an evidence entry in this report. All nine official source families lack authorization for automated ingestion. A historical meeting date gives no evidence of when Sentio received the filing. Point-in-time model evaluation remains ineligible pending rights-cleared disclosure history and compatible price observations.

## Regression results

Final local verification on 28 November 2026 used Docker for the database integrations.

| Suite | Passed | Skipped | Failed |
| --- | ---: | ---: | ---: |
| Java, full `mvn -q package` | 133 | 3 | 0 |
| Python, `python3 -m unittest discover -s research -v` | 40 | 0 | 0 |
| Dashboard, `npm test` against the production build, including browser subtests | 35 | 0 | 0 |

The three Java skips were the opt-in GDELT DOC live smoke test, RSS live capture and retained RSS replay. Their environment switches were unset. The full Java run exercised PostgreSQL, Kafka and Redis integration tests. The first Java attempt skipped database integrations while Docker was unavailable. An initial browser run stopped during local server startup. The final browser run used a fresh production build and loopback server. Dashboard lint and the production TypeScript check also passed.

## Implementation files

| Area | Files |
| --- | --- |
| Ingestion and identity | `CorporateEventIngestionService.java`, `CorporateEventSourceRegistry.java`, `CorporateDisclosureImport.java`, `FinancialEventClassifier.java` |
| Storage and retrieval | `ProspectiveObservationStore.java`, `V9__corporate_event_metadata.sql`, `CorporateEventController.java` |
| Research dashboard | `sentio-ui/src/app/dashboard/analytics/page.tsx`, `sentio-ui/src/components/shared/CorporateEvents.tsx`, `sentio-ui/src/lib/api.ts`, `sentio-ui/src/lib/decode.ts` |
| Fixtures and tests | `research/fixtures/corporate-events/reliance.synthetic.jsonl`, `CorporateDisclosurePostgresTest.java`, `CorporateEventSourceRegistryTest.java`, `DisclosureTopicTest.java`, `sentio-ui/tests/fixtures.mjs`, `sentio-ui/tests/workspace.test.mjs` |
| Evidence and access request | This report and [the unsent NSE academic request](NSE_ACADEMIC_DATA_REQUEST.md) |
