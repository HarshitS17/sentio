package com.sentio.market;

import com.sentio.repository.ProspectiveObservationStore;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;

/** Explicit one-record entry point; no startup timer, provider calls, or Kafka subscription. */
@Service
@RequiredArgsConstructor
public class ProspectiveCollectionService {
    private final ProspectiveObservationStore store;
    private final ProspectiveCollectionHealth health;

    public Mono<Boolean> collectOnce(ProspectiveObservation row) {
        return store.save(row)
                .retryWhen(Retry.backoff(3, Duration.ofMillis(200))
                        .maxBackoff(Duration.ofSeconds(2))
                        .filter(TransientDataAccessException.class::isInstance)
                        .doBeforeRetry(signal -> health.retry()))
                .doOnNext(inserted -> { if (!inserted) health.duplicate(); })
                .doOnError(error -> {
                    health.collectionFailure();
                    if (error.getMessage() != null && error.getMessage().contains("prospective_event_clock"))
                        health.timestampAnomaly();
                });
    }
}
