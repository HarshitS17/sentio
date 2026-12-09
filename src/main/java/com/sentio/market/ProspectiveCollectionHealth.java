package com.sentio.market;

import com.sentio.repository.ProspectiveObservationStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

/** Internal snapshot; durable counts/timestamps come from PostgreSQL, not process memory. */
@Service
@RequiredArgsConstructor
public class ProspectiveCollectionHealth {
    private final ProspectiveObservationStore store;
    private final AtomicLong duplicates = new AtomicLong();
    private final AtomicLong providerFailures = new AtomicLong();
    private final AtomicLong collectionFailures = new AtomicLong();
    private final AtomicLong retries = new AtomicLong();
    private final AtomicLong deadLetters = new AtomicLong();
    private final AtomicLong timestampAnomalies = new AtomicLong();

    public void duplicate() { duplicates.incrementAndGet(); }
    public void providerFailure() { providerFailures.incrementAndGet(); }
    public void collectionFailure() { collectionFailures.incrementAndGet(); }
    public void retry() { retries.incrementAndGet(); }
    public void deadLetter() { deadLetters.incrementAndGet(); }
    public void timestampAnomaly() { timestampAnomalies.incrementAndGet(); }

    public Mono<Snapshot> snapshot(String sourceId) {
        return store.health(sourceId).map(row -> new Snapshot(sourceId, row.observationCount(),
                row.lastSuccessfulCollection(), row.lastSuccessfulCollection() == null ? null
                        : Duration.between(row.lastSuccessfulCollection(), Instant.now()),
                duplicates.get(), providerFailures.get(), collectionFailures.get(), retries.get(), deadLetters.get(),
                timestampAnomalies.get(), null));
    }

    public record Snapshot(String sourceId, long observationCount, Instant lastSuccessfulCollection,
                           Duration sourceFreshness, long duplicateSuppressions, long providerFailures,
                           long collectionFailures,
                           long retries, long deadLetters, long timestampAnomalies,
                           Long kafkaConsumerLag) {}
}
