package com.sentio.market;

import com.sentio.repository.ProspectiveObservationStore;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ProspectiveCollectionServiceTest {
    @Test
    void duplicateIsCountedAndNoRetryOccurs() {
        var store = mock(ProspectiveObservationStore.class);
        var health = new ProspectiveCollectionHealth(store);
        var service = new ProspectiveCollectionService(store, health);
        var row = row();
        when(store.save(row)).thenReturn(Mono.just(false));
        assertThat(service.collectOnce(row).block()).isFalse();
        verify(store).save(row);
        when(store.health("fixture")).thenReturn(Mono.just(
                new ProspectiveObservationStore.SourceHealth(0, null)));
        assertThat(health.snapshot("fixture").block().duplicateSuppressions()).isEqualTo(1);
    }

    @Test
    void transientOutageRetriesWithBoundAndPermanentErrorDoesNotRetry() {
        var store = mock(ProspectiveObservationStore.class);
        var health = new ProspectiveCollectionHealth(store);
        var service = new ProspectiveCollectionService(store, health);
        var row = row();
        var attempts = new AtomicInteger();
        when(store.save(row)).thenReturn(Mono.defer(() -> attempts.incrementAndGet() < 3
                ? Mono.error(new TransientDataAccessResourceException("temporary database outage"))
                : Mono.just(true)));
        assertThat(service.collectOnce(row).block(Duration.ofSeconds(10))).isTrue();
        assertThat(attempts.get()).isEqualTo(3);
        when(store.save(row)).thenReturn(Mono.error(new IllegalArgumentException("rights missing")));
        assertThatThrownBy(() -> service.collectOnce(row).block()).isInstanceOf(IllegalArgumentException.class);
        when(store.health("fixture")).thenReturn(Mono.just(
                new ProspectiveObservationStore.SourceHealth(1, null)));
        var snapshot = health.snapshot("fixture").block();
        assertThat(snapshot.retries()).isEqualTo(2);
        assertThat(snapshot.collectionFailures()).isEqualTo(1);
    }

    private static ProspectiveObservation row() {
        return new ProspectiveObservation(ProspectiveObservation.Type.PRICE, "NSE_EQ|INE002A01018",
                "RELIANCE", "fixture", "one", "https://fixture.test/price", null,
                null, null, new BigDecimal("100"), "INR/share", null, null, null,
                "a".repeat(64), "prospective-v1", null,
                "https://fixture.test/provenance", "fixture-rights-v1");
    }
}
