# SENTIO — Final Infrastructure Integration Verification

**Date:** 2026-11-03
**Scope:** Live Kafka/Redis infrastructure, backend tests, and controlled pipeline smoke checks
**Repository:** `/Users/saini/Downloads/sentio`

## Executive summary

Docker Compose Kafka and Redis were brought up and checked with service-level commands. The required topics, including both DLQs, exist. The full Maven suite passed on Java 17: 17 tests, zero failures, zero errors. A temporary Spring application connected to the Compose Kafka and Redis services, processed controlled records through sentiment scoring and aggregation, and served the resulting data through REST and SSE.

The main pipeline path from a record already on Kafka through scoring, Redis aggregation, REST, and SSE is verified live. RSS feed polling itself was not part of this deterministic live smoke test: controlled records were published directly to `raw-news`. Temporary producer outage and DLQ-publication outage scenarios were not injected live. The Redis replay check used a consumer offset reset to replay the last processed record; it verified idempotent aggregation but did not force a real process failure in the exact post-Redis/pre-ack window.

A deployment configuration issue was found: `docker-compose.prod.yml` supplies `KAFKA_BOOTSTRAP_SERVERS` and `REDIS_HOST`/`REDIS_PORT`, while Spring Boot binds the application properties from `SPRING_KAFKA_BOOTSTRAP_SERVERS` and `SPRING_DATA_REDIS_HOST`/`SPRING_DATA_REDIS_PORT`. The temporary app therefore used the Spring-prefixed variables explicitly. The production Compose environment mapping should be corrected before relying on that file to connect the app to its peer services. No configuration change was made during this verification.

## Environment and infrastructure

- Docker Engine responded successfully. The existing `docker-compose.yml` stack was used; ZooKeeper, Kafka, and Redis were all `Up` when checked with `docker compose ps`.
- The development Compose file has no health checks. Readiness was verified directly: Kafka broker API/topic commands succeeded, Redis returned `PONG`, and the application health endpoint reported both components operational.
- Kafka ran as `confluentinc/cp-kafka:7.5.0`; Redis ran as `redis:7-alpine`.
- Required topics present: `raw-news`, `price-tick`, `sentiment-out`, `raw-news-dlq`, and `sentiment-out-dlq`.
- Both DLQ topics were described live with one partition and replication factor one; partition 0 had leader/replica/ISR broker 1001. The application topics are configured in source for one partition and one replica.
- Redis connectivity was verified by `docker compose exec redis redis-cli PING` → `PONG`.
- Kafka connectivity was verified by broker API and live topic list/describe commands.

## Backend test suite

Command:

```sh
JAVA_HOME=/opt/homebrew/Cellar/openjdk@17/17.0.19/libexec/openjdk.jdk/Contents/Home ./mvnw -o test
```

Result: **BUILD SUCCESS — 17 tests, 0 failures, 0 errors, 0 skipped.** This includes the 16 targeted backend tests and `SentioApplicationTests.contextLoads`, which started in 1.489 seconds. The test log records Kafka cluster metadata and consumer group coordination at `localhost:9092`.

The context test ran in the presence of the live Compose Kafka broker. The host also had a separate Redis process listening on localhost port 6379, so this host-launched Maven run should not be represented as proof that the test context used the Compose Redis instance. The separate temporary containerized smoke-test application below explicitly connected to Compose Redis using Docker DNS and provides that live Redis evidence.

Full Maven output was captured at `/private/tmp/sentio-full-maven-elevated.log`.

## Pipeline smoke scenarios

All fixtures were controlled and deterministic; no external RSS feed or Yahoo Finance response was used as test input. The app’s scheduled RSS and price pollers were disabled for this smoke run to avoid nondeterministic external data. The temporary app listened on host port 8081 and joined the existing Compose network with explicit Spring property environment variables.

| Scenario | Exact test | Expected result | Actual result / evidence | Status |
|---|---|---|---|---|
| Application readiness | Started the temporary Spring app against `kafka:29092` and `redis:6379`; requested `GET /api/health` | App reports Kafka and Redis operational | HTTP 200; JSON status `operational`, with both `redis` and `kafka` operational | **Passed** |
| Controlled Kafka ingestion and sentiment scoring | Published a keyed AAPL article to `raw-news`: “Compose fixture: Apple reports excellent success, massive gains, and strong profits” | Processor consumes it and publishes a positive score to `sentiment-out` | REST snapshot showed the fixture with compound `0.9432`, label `POSITIVE` | **Passed** |
| Neutral sentiment fixture | Published “Compose network fixture: retailer reports record earnings and raised guidance” to `raw-news` | Record is scored and appears in aggregation | Snapshot included the fixture with compound `0.0`, label `NEUTRAL` | **Passed** |
| Redis aggregation | Read `snapshot:AAPL` and `results:AAPL` from the Compose Redis container after processing | Snapshot and rolling list contain processed results | `snapshot:AAPL` contained rolling average `0.5150799727439881`, trend `POSITIVE`, sample count `50`, and controlled headlines; list length was 50 | **Passed** |
| REST response | Requested `GET /api/sentiment/snapshot/AAPL` | REST returns the Redis-backed aggregate | HTTP 200 with the same rolling average, trend, sample count, and recent controlled headlines as Redis | **Passed** |
| SSE update delivery | Connected to `/api/sentiment/stream/AAPL`, then published “Compose SSE fixture: product launch achieves wonderful success and record sales” | Existing stream receives a new sentiment event | Stream emitted `event:sentiment-update` with compound `0.8126`, label `POSITIVE`, and updated rolling average `0.5150799727439881` (captured during the stream session; snapshot subsequently recorded the same fixture) | **Passed** |
| Malformed raw record and DLQ | Published `AAPL:{malformed-compose-dlq-fixture` to `raw-news`; consumed `raw-news-dlq` | Invalid record is sent to raw-news DLQ; source consumption advances only after DLQ publication succeeds | DLQ consumer showed the controlled malformed record. `sentio-group` reached offset 577 with log end 577 and lag 0 after handling | **Passed** |
| Aggregator replay / duplicate protection | Stopped the temporary app, reset inactive `sentio-aggregator` group offset to replay the last processed `sentiment-out` record, then restarted the app | Redelivery is processed without adding a duplicate rolling-list item | Aggregator consumed offset 508 again and returned to offset 509 with lag 0. Redis list remained capped at 50; the controlled SSE fixture appeared once | **Passed with simulated replay** |
| Temporary Kafka publishing failure | No broker/network fault was injected during a controlled publish | Producer retry should eventually publish, or retain source work for retry | Not exercised live. Producer retry behavior has targeted mock-based test coverage, but that does not establish live fault behavior | **Not verified live** |
| DLQ publication failure and original-message redelivery | No DLQ broker failure was injected | Source record remains unacknowledged and can be redelivered until DLQ publish succeeds | Not exercised live | **Not verified live** |
| RSS source ingestion | No external feed was used; controlled input was sent directly to `raw-news` | RSS scraper fetches/parses a controlled feed and publishes to Kafka | RSS-to-Kafka source leg was not exercised live; scraper behavior is covered by targeted tests, not this infrastructure run | **Not verified live** |

### Evidence interpretation

- The API snapshot and Redis snapshot returned the same values for the verified aggregate. The key was `snapshot:AAPL`.
- The SSE check confirmed delivery from the live aggregation path; the client was intentionally time-limited after capturing the event.
- The replay test was performed by resetting a consumer offset while the app was stopped. It demonstrates duplicate handling on Kafka redelivery, but is not equivalent to crashing the process at the precise point after Redis succeeds and before Kafka acknowledgement.
- The malformed-record check verifies successful DLQ publication and source progress. It does not verify behavior when the DLQ itself is unavailable.

## Findings and follow-up

1. **Production Compose environment variable mismatch — corrected after the live verification.** The file had used `KAFKA_BOOTSTRAP_SERVERS`, `REDIS_HOST`, and `REDIS_PORT`, which do not bind to the Spring properties in `application.yaml`. `docker-compose.prod.yml` now sets `SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:29092`, `SPRING_DATA_REDIS_HOST=redis`, and `SPRING_DATA_REDIS_PORT=6379`. `docker compose -f docker-compose.prod.yml config --quiet` passed, and a sanitized resolved-config assertion confirmed these exact mappings. This validates Compose configuration and values; no production app connectivity test was run after the correction.
2. **Three requested fault/source scenarios remain unverified live:** temporary Kafka publishing failure, DLQ publication failure with source redelivery, and actual RSS fetching/parsing into Kafka. The report does not treat mock tests as a substitute for those live checks.
3. **The local host has a separate Redis listener on port 6379.** Host-launched tests using default Redis settings can talk to that Redis instead of Compose Redis. Use Docker DNS from the app container or explicitly set the Spring Redis host when running local integration tests.

## Cleanup and repository state

- The temporary smoke-test application was stopped after collecting evidence.
- Kafka, ZooKeeper, and Redis Compose services were left running, as requested for infrastructure verification. No volumes or data were removed.
- Controlled fixture records and resulting keys remain in the existing Kafka/Redis data stores; they were not purged.
- The follow-up changed only the three production Compose environment variable names and this report. No business logic or frontend code was changed. No commit, push, branch reset, repository reset, or cleanup was performed. Existing user changes were preserved.

## Final three reliability scenarios — isolated integration follow-up

These scenarios were verified on 2026-11-03 with `FinalReliabilityScenariosIntegrationTest`. The suite starts an in-process Kafka KRaft broker on an ephemeral local port and serves a deterministic RSS XML fixture from a loopback HTTP server. KafkaTemplate calls receive controlled one-time/temporary failures; subsequent sends, topic reads, and consumer offset checks use real Kafka clients and the isolated broker. This is **isolated integration verification**, not a fault-injection run against the development Compose broker.

Command:

```sh
JAVA_HOME=/opt/homebrew/Cellar/openjdk@17/17.0.19/libexec/openjdk.jdk/Contents/Home ./mvnw -o -Dtest=FinalReliabilityScenariosIntegrationTest test
```

Result: **BUILD SUCCESS — 3 tests, 0 failures, 0 errors, 0 skipped.** Maven output was captured at `/private/tmp/sentio-final-three-test.log`.

| Scenario | Exact setup and injected failure | Observed result and evidence | Status |
|---|---|---|---|
| RSS source ingestion and failed-publish deduplication | Served a fixed RSS 2.0 item from a local HTTP server. First four sends to embedded broker topic `raw-news` returned failed futures; then the same feed URL was polled again. | The first poll fetched/parsed the fixture but exhausted its publish retries. The next poll fetched it again and published it; the test consumed the Kafka record and asserted ticker key `AAPL`, fixture headline, and source URL. A third poll fetched the feed but did not publish the now-seen URL. Assertions confirmed 3 fetches and exactly 5 send attempts (4 failed, 1 successful). | **Passed — isolated integration** |
| Temporary Kafka publishing failure and recovery | Sent a controlled positive article to a unique source topic consumed by a real `SentimentProcessorService`/`KafkaReceiver`. The first KafkaTemplate send to `sentiment-out` returned a failed future; the retry performed a real send. | The embedded-broker consumer read the resulting `SentimentResult`, with the original headline and positive score (>0.05). The source group committed offset 1 after successful output. KafkaTemplate send assertion recorded 2 attempts (one injected failure, one successful publish). | **Passed — isolated integration** |
| DLQ publish failure and source redelivery | Sent malformed controlled JSON to a unique source topic consumed by a real KafkaReceiver. The first `raw-news-dlq` send returned a failed future. The second attempt was gated while the test checked source offset and DLQ contents. | Before recovery, the source offset had no commit (or remained at 0), and the DLQ consumer had no record. The consumer stream retried and called the DLQ publisher a second time. After releasing the gate, the real send delivered the exact original key/value to `raw-news-dlq`; the source group then committed offset 1. The test asserted exactly 2 DLQ send attempts. | **Passed — isolated integration** |

The initial non-elevated test invocation compiled but could not start the embedded broker because the sandbox denied local socket binding. The same targeted suite was rerun with local socket access and passed. Development Compose Kafka, Redis, and ZooKeeper were not used, restarted, or recreated for these tests.

## Finding #22 — complete Maven verification

The complete suite, including the new integration class, was run on Java 17 with:

```sh
JAVA_HOME=/opt/homebrew/Cellar/openjdk@17/17.0.19/libexec/openjdk.jdk/Contents/Home ./mvnw -o test
```

**Maven exit code: 0 (`BUILD SUCCESS`).** Surefire XML reports were independently summed:

| Test class | Tests | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| `RssScraperTest` | 5 | 5 | 0 | 0 | 0 |
| `YahooPricePollerTest` | 3 | 3 | 0 | 0 | 0 |
| `SentimentAggregatorTest` | 4 | 4 | 0 | 0 | 0 |
| `SentimentProcessorServiceTest` | 4 | 4 | 0 | 0 | 0 |
| `SentioApplicationTests` | 1 | 1 | 0 | 0 | 0 |
| `FinalReliabilityScenariosIntegrationTest` | 3 | 3 | 0 | 0 | 0 |
| **Total** | **20** | **20** | **0** | **0** | **0** |

The counts reconcile: 5 + 3 + 4 + 4 + 1 + 3 = 20; passed + failures + errors + skipped = 20. Maven’s final summary also reports 20 tests, 0 failures/errors/skips. The context test connected to the existing development Kafka at `localhost:9092` and logged cluster ID `sRVA_2eHQ1WCUBuSskwvLQ`.

The first full-suite attempt exposed that the new embedded broker defaulted to the global Spring Kafka bootstrap property, which made the later context test point at the embedded broker’s closed port. The integration test was adjusted to publish its broker address under a test-specific property instead. This is test setup only; application and deployment code were not changed. The complete suite was rerun afterward and passed. Final Maven output is at `/private/tmp/sentio-finding22-full-suite-final.log`.
