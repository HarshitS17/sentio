# Sentio

Sentio is an India-first financial intelligence research project. It includes a local Spring Boot backend and a Next.js workspace for source-linked news, sentiment and raw price observations. The research tools assess data eligibility, reproduce offline experiments and inspect evidence from corporate filings.

## Try the research demo

From the repository root, with Python 3.11 or later:

```sh
python3 -B research/demo_foundation.py
```

The demo uses synthetic voting documents and the real eligibility gate. It shows inline outcomes with evidence offsets, abstentions for tallies and conflicting meeting scope, and a blocked real-data eligibility check when evidence is absent. It needs only Python's standard library and uses no network, credentials, database or downloads.

## Capability matrix

| Area | Verified capability | Current boundary |
| --- | --- | --- |
| News and sentiment workspace | REST and SSE, source-linked news, security details and a browser-local watchlist | Displays available observations. External polling is off in the default configuration. Login, account sync and alert delivery are unavailable. |
| India issuer and disclosure intake | Five reviewed NSE EQ mappings, conservative issuer matching, permission-gated operator import and append-only revisions | Successful India imports and replay checks use synthetic data. Real NSE/BSE collection, retention and processing rights still need review. |
| GDELT metadata | Bounded RSS and DOC adapters, source grants, duplicate handling and conservative matching | The authorized India-first RSS attempt stored zero qualifying observations. A live feed response did not establish coverage. |
| Historical research | Point-in-time evidence gate, revision-aware exports, and six research model comparisons on common holdout rows | No qualifying real joint India dataset has been established. Synthetic scores are fixture checks. |
| US research fallback | Retrospective AAPL and multi-security SEC experiments with frozen reports | Filing presence and typed SEC events did not improve the relevant baselines. US archive findings cannot establish India performance. |
| Document intelligence | Offline SEC vote proposal extraction, evidence spans and a review queue | The frozen hybrid emitted three supported results across eight filings and missed all nine grouped binary outcomes. Results are exploratory. |
| Forecasts and trading | Offline research code and reproducible baselines | No public forecasts, trading signals or demonstrated predictive superiority. |

[Research foundation release, audit, and roadmap](research/FOUNDATION_RELEASE.md) · [India research objective and evidence gate](docs/INDIA_PREDICTION_MVP.md)

## Architecture and local development

The application uses Spring Boot WebFlux, Kafka, VADER, PostgreSQL and Redis. Kafka carries ingestion events through scoring and aggregation. PostgreSQL holds durable observations and research revisions, Redis serves rolling state, and REST and SSE support the workspace. The offline Python tools use local files or a read-only research export. Document intelligence runs separately from both application ingestion and price-model evaluation.

For local development use JDK 25, Docker Compose, the Maven wrapper, and Node 22 or later for the frontend. The setup guide covers starting services, applying database migrations, local secrets and running a fresh fixture-backed workspace. Set external polling off for an offline local application session. The one-command research demo above does not start the application. [Local backend and frontend setup](sentio-ui/README.md) · [API contracts](API_CONTRACTS.md) · [Research exporter and pipeline](research/README.md)

Exact versions, frozen benchmark replay instructions, test results and checkpoint SHAs are in the [research foundation release](research/FOUNDATION_RELEASE.md).
