# M5.11 — NSE local historical import readiness

## Decision

The operator workflow supports local historical price, action and disclosure CSV files for the five reviewed NSE EQ mappings. The sole installed grant covers Sentio-authored synthetic fixtures. The 1 December 2026 EPR reply identified official resources and reported that adjusted prices are unavailable. Permission for archival and automated processing remains unresolved. No NSE file was downloaded, imported or exported for this milestone.

## Verification evidence

A disposable PostgreSQL 16 instance applied V1–V10. The test invoked the actual Java operator command and read the results using SQL and the Python exporter. Its frozen synthetic output is available locally. [Manifest](fixtures/nse-import/verified-export/manifest.json) · [Revision records](fixtures/nse-import/verified-export/records.jsonl) · [Manifest checksum](fixtures/nse-import/verified-export/manifest.sha256)

| Check | Observed result |
| --- | --- |
| Durable data | **4 logical records, 5 V8 observations, 5 file audits.** Two initial daily bars, one split and one disclosure were inserted. A corrected RELIANCE close added the fifth observation and pointed to its predecessor. The disclosure also produced one V9 synthetic metadata row. |
| Replay and concurrency | Two concurrent first imports of the price file inserted 2 and 0 observations. Exact replay returned 2 duplicates. A separately fingerprinted CRLF copy linked its 2 rows to existing observations. Reusing that copy with different original-file provenance was rejected. |
| Atomic rejection | A two-row price file contained a new session followed by a conflicting revision. Both the observation count and file count stayed at 4. A later correction with an older supplied correction clock was rejected. PostgreSQL rejected deletion from the observation, file-audit and membership tables. |
| Permissions | Real-source import returned DENIED. Selecting real mode for the fixture source was also denied. Fixture-mode import against a database outside the fixture namespace failed. Preview left the database empty. |
| Time integrity | All five observations had equal, database-generated first-seen and ingestion times on 1 December 2026. The two initial trade dates were 5 January 2026. An export at 9 January returned 0 observations. A database cutoff before the correction selected the original synthetic close of 105. The later cutoff selected 107 and retained both revisions. |
| Export | Two independent exports at the same cutoff produced byte-identical records, manifest and checksum. Both checksums were independently recomputed. Raw closes had no adjusted close and the existing model manifest validator denied training. |

The frozen cutoff was `2026-12-01T13:24:06.844339Z`. The SHA-256 of records.jsonl was `c079cdb4cd1a7d6e12dc7ceccfa1c28220e6c8c90c96b8d402f4c58d69324346`. A new import into a fresh database will have new receipt times and new export hashes.

## File contract

Input is a regular, non-symlink UTF-8 CSV with a header. Each file contains one source and one record type. Headers must match the order below. Use an empty cell for an unavailable optional value. Dates use YYYY-MM-DD. Publication and correction timestamps require an ISO date, time with seconds, and explicit UTC offset, with at most six fractional digits.

All three headers start with `source,kind,symbol,isin,revision,published_at,corrected_at`.

| Type | Remaining columns in order | Field semantics |
| --- | --- | --- |
| PRICE | `trade_date,currency,volume_unit,open,high,low,close,volume,turnover_inr` | As-traded OHLC in INR, volume in whole SHARES, optional nonnegative turnover in INR. Key includes ISIN and session. |
| ACTION | `action_id,action_type,event_date,announcement_date,record_date,effective_date,effective_at,new_shares,old_shares,cash_per_share,currency` | Stable source action ID. Keep each supplied date separately. At least one source date or effective timestamp is required. A supplied timestamp and date must agree in Asia/Kolkata. Ratios and cash amounts may be unknown. Currency is INR. |
| DISCLOSURE | `document_id,document_url,title,category` | Stable source document ID and original HTTPS URL. Category is optional. M5.10 validates ownership, document URL and grants and writes the title classification, category and classifier version. |

Action types are SPLIT, BONUS, DIVIDEND, DEMERGER, MERGER, RIGHTS and OTHER. Supply both legs of any ratio. For a split, new shares means the total replacement shares issued for old shares. For a bonus, it means additional shares issued for old shares. Cash per share is permitted only on dividends. An action without sufficient adjustment terms remains useful metadata.

The parser checks exact pilot symbol, ISIN and EQ association and accepts confirmed REGULAR or SPECIAL sessions from the installed 2026 NSE calendar. Closed, pending, future and unsupported price sessions fail. Unknown years require a reviewed calendar extension. Each OHLC value is finite and positive, low bounds both open and close, and high bounds both from above. Prices and amounts accept up to 14 integral and 6 fractional digits. Volume must fit a nonnegative signed 64-bit integer. A duplicate logical key anywhere in a single file rejects the file.

The input limits are 2 MiB, 5,000 data records and 1,000 characters per cell. The parser handles CSV quoting, checks column counts and rejects controls, surrounding whitespace and formula-leading cells. XLSX, macro-enabled workbooks and compressed containers are unsupported. The importer never opens an archive, evaluates a formula or follows a document link. No workbook parser was added to the existing runtime.

A direct import fingerprints the exact incoming bytes. For an operator-mapped CSV, supply the original CSV and a mapping review reference as the last two arguments. Both files are bounded and the audit records both hashes. The original permits up to 128 columns. The mapping review must establish field meanings, units, row selection and transformations. Hashes prove byte identity. The importer validates the canonical rows and cannot independently establish that a manual transformation was faithful. Do not represent a converted file as a direct original.

## Authorization and storage

The installed registry is `src/main/resources/market/historical-import-grants.json`. It is trusted application configuration, outside the dataset. An unknown source, mode mismatch, out-of-scope security, unapproved dataset type or missing purpose fails closed. Import needs archive, read, integrity-check and file-checksum permission. Export separately requires local-export permission. A grant includes evidence, provenance URL, attribution, permitted securities and retention constraints. Synthetic writes require both fixture mode and an actual database name beginning with `sentio_fixture_`. This naming check isolates fixtures operationally. PostgreSQL credentials and roles still control access.

Real grants must explicitly permit local append-only retention. An expiring or deletion-limited agreement is incompatible with this workflow until an approved retention design exists. For disclosures, the historical grant and the M5.10 source grant must agree on rights evidence, provenance and issuer scope. An import grant alone cannot enable API display.

V3 bars lack append-only revisions. V5 bars require availability and adjustment-version clocks even when the source supplied neither. V8 already provides immutable observations, security-scoped grants, supersession and database-generated clocks. V10 therefore adds only file audits and file-to-observation membership. V8 stores raw close or action type. V10 stores validated OHLCV or structured action fields, operator identity, original and canonical SHA-256, mapping reference, validation profile, catalog and calendar fingerprints, and the grant in force. Disclosures go through the existing V8/V9 corporate-event service in the same transaction. The six-model tables receive no rows from this path.

Each file commits atomically. Concurrent imports for a source serialize with a transaction-scoped PostgreSQL advisory lock. A new key starts at revision 1. A changed record needs the next positive revision. A supplied correction time must follow previously known source times. Unknown correction times remain empty. Revision numbers express the reviewed sequence within the source record. Operators must establish the sequence before submitting a correction. Replaying an older known revision preserves the latest one. Repackaging identical rows in different file bytes records the new file evidence without adding V8 observations.

## Local operator commands

Production requires separately approved, unchanged copies of `nse-pilot-2026-11-18.csv` and `nse-cm-sessions-2026.csv`. Set `SENTIO_NSE_REFERENCE_DIR` to their directory (default `src/main/resources/market` relative to the working directory). The loader checks both against pinned hashes when used. Neither ships in the application. Possession grants no import rights.

Surefire and the fixture commands below explicitly use test-only synthetic references. The catalog exercises the five identifier constants and two dummy entries. The calendar is fictional. Never use this switch or test classpath for production. The Python price audit tests use synthetic rows. Only the pinned archive test skips when the separately held `research/data/bokeh/stocks.csv.gz` is absent. Run it locally with `python3 -m unittest discover -s research -p test_price_integrity.py`.

Run from the repository root. Validation and preview require the Java classpath and make no database or provider requests. The build may resolve missing Maven dependencies.

```sh
mvn -q compile dependency:build-classpath -Dmdep.outputFile=target/operator.classpath
import_cp="target/classes:src/test/resources:$(cat target/operator.classpath)"
import_main=com.sentio.market.HistoricalDatasetImport
fixture_dir=research/fixtures/nse-import
java -Dsentio.syntheticReferences=true -cp "$import_cp" "$import_main" validate fixture FIXTURE_NSE_HISTORY PRICE operator-1 "$fixture_dir/prices.csv"
java -Dsentio.syntheticReferences=true -cp "$import_cp" "$import_main" preview fixture FIXTURE_NSE_HISTORY ACTION operator-1 "$fixture_dir/actions.csv"
```

For the following commands, configure `SENTIO_DISCLOSURE_DB_URL` privately as the R2DBC URL of a disposable `sentio_fixture_*` database migrated through V10. Use a local database role permitted to select and insert the relevant records. Supply the accountable operator identifier. That identifier is an audit label, not an authentication credential.

```sh
java -Dsentio.syntheticReferences=true -cp "$import_cp" "$import_main" import fixture FIXTURE_NSE_HISTORY PRICE operator-1 "$fixture_dir/prices.csv"
java -Dsentio.syntheticReferences=true -cp "$import_cp" "$import_main" import fixture FIXTURE_NSE_HISTORY ACTION operator-1 "$fixture_dir/actions.csv"
java -Dsentio.syntheticReferences=true -cp "$import_cp" "$import_main" import fixture FIXTURE_NSE_HISTORY DISCLOSURE operator-1 "$fixture_dir/disclosures.csv"
java -Dsentio.syntheticReferences=true -cp "$import_cp" "$import_main" replay fixture FIXTURE_NSE_HISTORY PRICE operator-1 "$fixture_dir/prices.csv"
```

Preview prints up to ten normalized records and validates the full file. The import summary reports inserted, revised, duplicate and rejected counts. Validation stops at the first invalid row and identifies its CSV record number. On a parse failure the rejected count covers the detected bad record. On a known transaction rejection it covers the parsed batch. A denied file or invalid header can fail before any records are counted. Replay requires a prior receipt for the exact source bytes and matching original-file provenance. A transport failure during commit reports UNCONFIRMED. After restoring connectivity, replay verifies the receipt, or reports that the file needs import.

## Cutoffs, adjustments and export

The trade date identifies an exchange session. Publication and correction timestamps describe upstream events. The V8 insert trigger assigns first-seen and ingestion times. The V10 file-completion trigger stamps the completed batch using the database clock. A historical import today acquires a receipt today even if the trade date is years earlier. The export uses one repeatable-read snapshot and requires both the V8 receipt and the completed file audit to be visible by an explicit elapsed cutoff. File completion is a database insert timestamp inside the transaction, not an independently measured commit timestamp.

Set standard libpq connection settings privately for the same database. Capture the cutoff explicitly and reuse it for reproduction. Choose a fresh private output directory on each run.

```sh
research_cutoff=$(psql -XAtc "SELECT clock_timestamp()")
python3 research/historical_import_export.py --source FIXTURE_NSE_HISTORY \
  --cutoff "$research_cutoff" --output /private/tmp/sentio-m511-snapshot
(cd /private/tmp/sentio-m511-snapshot && shasum -a 256 -c manifest.sha256)
```

The output contains records.jsonl, manifest.json and manifest.sha256. The manifest also hashes records.jsonl, cites source files and records the cutoff, source policy, validation evidence and logical/revision counts. Each record carries its security key, revision chain, source fields, source-file memberships, actual receipt, validation result and latest-visible flag. The bounded export rejects snapshots above 20,000 file memberships. Permission is checked at export and against stored grants. Output is private integrity material. The existing model manifest validator rejects it because training and evaluation purposes are absent.

Raw price exports always have a null adjusted close and status UNADJUSTED. The separate Python arithmetic interface accepts a dated, issuer-specific action coverage review, explicit backward split/bonus methodology and provenance. It checks the availability of the review and each action by cutoff. For a price before an effective session, a 2-for-1 split gives an exact factor of 1/2. A 1-for-1 bonus also gives 1/2. The effective-session price is already on the new share basis. Missing terms, incomplete coverage, ambiguous versions, dividends, demergers and other unsupported actions return INCOMPLETE. It performs no dividend reinvestment or implied-factor estimation. The helper returns an arithmetic result only. Turning that into an eligible series would also require a licensed, historically versioned adjustment policy and action history.

## Full regression results, 1 December 2026

| Suite | Passed | Skipped | Failures |
| --- | ---: | ---: | ---: |
| Java, full Maven package | 154 | 3 | 0 |
| Python, full unittest discovery | 45 | 0 | 0 |
| Frontend, production browser suite including subtests | 35 | 0 | 0 |

The Java total includes 21 new CSV and authorization cases. The three skips were the opt-in GDELT DOC live smoke, RSS live capture and retained RSS replay. Docker-backed PostgreSQL, Kafka and Redis checks ran. The Python suite includes four new adjustment tests and a cross-language PostgreSQL workflow that runs the real CLI, inspects SQL rows, and checks Python export contents and the evaluation gate.

Frontend lint passed. The default Turbopack build could not load its native macOS ARM binding. The production build and TypeScript check succeeded using Next's Webpack option. The first browser run lacked the matching Chromium binary. Installing the matching headless test shell allowed all 35 checks to run. No frontend source or package configuration changed in M5.11.

## Files changed in M5.11

| Area | Repository paths |
| --- | --- |
| Build | `pom.xml` declares Jackson CSV |
| Operator, policy and parsing | `src/main/java/com/sentio/market/HistoricalDatasetImport.java`, `HistoricalImportPolicy.java` and `HistoricalMarketCsv.java` in the same package |
| Disclosure reuse | `src/main/java/com/sentio/market/CorporateEventIngestionService.java` exposes its existing document validator to the package |
| Registry and schema | `src/main/resources/market/historical-import-grants.json`, `src/main/resources/db/migration/V10__historical_import_provenance.sql` |
| Python research | `research/historical_import_export.py`, `research/action_adjustments.py` |
| Tests | `src/test/java/com/sentio/market/HistoricalMarketCsvTest.java`, `research/test_historical_import_postgres.py`, `research/test_action_adjustments.py` |
| Synthetic inputs | `research/fixtures/nse-import/prices.csv`, `actions.csv` and `disclosures.csv` in the same directory |
| Frozen synthetic export | `research/fixtures/nse-import/verified-export/records.jsonl`, `manifest.json` and `manifest.sha256` in the same directory |
| Operator report | `research/M5_11_NSE_IMPORT_READINESS.md` |

## Next action after NSE replies

Check the actual written grant for the five securities, applicable fields and dates, original-file hashing, local retention duration, algorithmic processing, attribution and private derived exports. If compatible, record the evidence and precise scope in the reviewed registry and rebuild the local importer. Review the disclosure grant separately if needed. Verify one permitted original CSV, map it with a documented field/units review if necessary, run validate and preview, then import it into the designated local research database and verify its receipt and replay. Approval for a narrower purpose or for time-limited storage needs corresponding handling before import. The present evidence does not support a prediction experiment.
