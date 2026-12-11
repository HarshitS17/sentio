# RELIANCE source decision — 18 November 2026

## TejHQ

- **API capability (documented, not licensed for Sentio):** [TejHQ OpenAPI](https://tejhq.dev/docs) describes keyless `/v1/ohlcv/nse/RELIANCE` and `/v1/actions/RELIANCE`, plus free-key `/v1/adjusted/nse/RELIANCE`. The adjusted response supplies raw OHLCV, `adj_factor_cumulative` and `adj_close`. NSE coverage is claimed from 2010-01-04; RELIANCE-specific completeness was not measured. A free key has 1,000 calls/day and 300/min; keyless calls have 120/min per IP under the [data terms](https://tejhq.dev/data-terms). No key was obtained.
- **Adjustment conventions:** TejHQ documents split, bonus and dividend factors. [Its adjustment explanation](https://tejhq.dev/blog/split-bonus-dividend-adjusted-prices-india) says demergers, rights, buybacks and mergers carry factor 1.0. RELIANCE's 20 July 2023 Jio Financial demerger therefore remains an economic-return ambiguity. Historical adjusted values can be revised after later actions. Only close is adjusted; raw OHLCV remains raw. TejHQ reports reconciliation against Yahoo for a selected large-cap sample, but that is provider-reported validation, not an independent guarantee for this slice.
- **Provenance and rights:** [TejHQ explicitly states](https://tejhq.dev/data-terms) that it has no NSE/BSE exchange licence and cannot grant exchange rights. MIT covers code, not data. Its terms allow personal research, model training and indefinite private storage, while product use needs Pro/Team and raw-data redistribution is prohibited. Exchange terms still apply. Sentio is a public product, so neither a free key nor a Pro subscription alone establishes exchange-authorized storage, ML training, or display. No TejHQ data was requested, persisted or exposed.
- **Implementation:** `TejRelianceAdapter` remains disabled by default. Its documented-schema parser keeps raw and adjusted close separate, records cumulative factor and fetch/revision time, and flags missing adjustment, factor mismatch, historical ISIN differences and economically ambiguous actions. It does not write to PostgreSQL. Fixture tests verify these states.

## GDELT archive

The [official GDELT Article List (GAL) specification](https://blog.gdeltproject.org/announcing-the-gdelt-article-list-rss-feed/) describes minute-level gzip JSONL files with URL, title, domain, outlet, description and `date`. GDELT warns that `date` is an exact publisher publication time for only about 30% of articles; otherwise it can be when GDELT saw the item. Historical backfiles contain elevated duplicates. It is unsafe to interpret a backfilled `date` as the moment Sentio knew the article.

One officially documented archive object, `20200101000100.gal.json.gz`, returned HTTP 200 and was downloaded once to temporary storage (117,712 bytes reported by the server). It contained **1,247** JSONL records and **0** titles containing the exact phrase “Reliance Industries”. This is **one minute**, not a day or historical-coverage estimate. No article records were persisted. The temporary file was removed after inspection. Any future GAL importer must retain archive-file identity and actual import time, deduplicate URLs/stories, and separately verify publisher publication metadata before point-in-time training.

## Reproducible readiness query

With a read-only PostgreSQL URI for a licensed dataset, run:

```sh
psql "$SENTIO_PG_URI" -v ON_ERROR_STOP=1 -f scripts/reliance-readiness.sql
```

The query reads V3/V4 rows and reports stored date range, distinct sessions, adjustment quality, article and story counts, publishers, live availability and backfill counts. It returns `UNAVAILABLE` on an empty database. `RelianceReadinessSqlTest` executes the query against a migrated disposable PostgreSQL instance. SQL totals measure Sentio's stored records, not external source coverage; calendar gaps still require the exchange-calendar service and validated membership history.

**Decision:** hold TejHQ adapter disabled and collect a written exchange-authorized path for Sentio's planned storage, training and public product use. No prediction UI or probability is justified yet.
