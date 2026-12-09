package com.sentio.market;

import com.sentio.repository.ProspectiveObservationStore;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GdeltProspectiveCaptureTest {
    private static final Instant FROM = Instant.parse("2020-01-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2020-01-02T00:00:00Z");

    @Test
    void acceptsOnlyUnambiguousIssuerAndDoesNotStoreBody() {
        var adapter = mock(GdeltProspectiveMetadataAdapter.class);
        var store = mock(ProspectiveObservationStore.class);
        var permissions = grant();
        var seen = Instant.parse("2020-01-01T10:00:00Z");
        when(adapter.fetch(FROM, TO, 4)).thenReturn(Mono.just(List.of(
                result("Reliance Industries reports earnings", seen),
                result("Apple reports earnings", seen),
                result("Reliance Industries and Infosys report earnings", seen),
                new GdeltProspectiveMetadataAdapter.ParseResult(null, "INVALID_GDELT_METADATA"))));
        when(store.latestId(anyString(), anyString(), eq(ProspectiveObservation.Type.NEWS)))
                .thenReturn(Mono.empty());
        when(store.save(any())).thenReturn(Mono.just(true));
        var report = new GdeltProspectiveCapture(adapter, new SecurityRelevance(), permissions, store)
                .captureOnce(FROM, TO, 4).block();
        assertThat(report.retrieved()).isEqualTo(4);
        assertThat(report.inserted()).isEqualTo(1);
        assertThat(report.rejected()).isEqualTo(3);
        var captor = org.mockito.ArgumentCaptor.forClass(ProspectiveObservation.class);
        verify(store).save(captor.capture());
        assertThat(captor.getValue().securityKey()).isEqualTo(GdeltProspectiveCapture.SECURITY);
        assertThat(captor.getValue().headline()).isEqualTo("Reliance Industries reports earnings");
        assertThat(captor.getValue().toString()).doesNotContain("DO NOT STORE");
    }

    @Test
    void missingGrantStopsBeforeNetworkAndFutureObservationIsRejected() {
        var adapter = mock(GdeltProspectiveMetadataAdapter.class);
        var store = mock(ProspectiveObservationStore.class);
        assertThatThrownBy(() -> new GdeltProspectiveCapture(adapter, new SecurityRelevance(),
                new ProspectiveSourcePermissions(), store).captureOnce(FROM, TO, 1).block())
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(adapter);
        when(adapter.fetch(FROM, TO, 1)).thenReturn(Mono.just(List.of(result(
                "Reliance Industries reports earnings", Instant.now().plusSeconds(600)))));
        var report = new GdeltProspectiveCapture(adapter, new SecurityRelevance(), grant(), store)
                .captureOnce(FROM, TO, 1).block();
        assertThat(report.rejections()).containsExactly("FUTURE_GDELT_SEEN_TIME");
        verifyNoInteractions(store);
    }

    @Test
    void duplicateReplayIsCounted() {
        var adapter = mock(GdeltProspectiveMetadataAdapter.class);
        var store = mock(ProspectiveObservationStore.class);
        when(adapter.fetch(FROM, TO, 1)).thenReturn(Mono.just(List.of(result(
                "Reliance Industries reports earnings", Instant.parse("2020-01-01T10:00:00Z")))));
        when(store.latestId(anyString(), anyString(), eq(ProspectiveObservation.Type.NEWS)))
                .thenReturn(Mono.empty());
        when(store.save(any())).thenReturn(Mono.just(false));
        var report = new GdeltProspectiveCapture(adapter, new SecurityRelevance(), grant(), store)
                .captureOnce(FROM, TO, 1).block();
        assertThat(report.duplicates()).isEqualTo(1);
        assertThat(report.inserted()).isZero();
    }

    private static GdeltProspectiveMetadataAdapter.ParseResult result(String title, Instant seen) {
        return new GdeltProspectiveMetadataAdapter.ParseResult(
                new GdeltProspectiveMetadataAdapter.Candidate("a".repeat(64), "b".repeat(64),
                        title, "publisher.example", "https://publisher.example/story",
                        seen.toString(), seen), null);
    }

    private static ProspectiveSourcePermissions grant() {
        return new ProspectiveSourcePermissions(Map.of(GdeltProspectiveMetadataAdapter.SOURCE_ID,
                new ProspectiveSourcePermissions.Grant(GdeltProspectiveMetadataAdapter.PERMISSION_REF,
                        GdeltProspectiveMetadataAdapter.PROVENANCE_REF,
                        Set.of(ProspectiveObservation.Type.NEWS),
                        Map.of(GdeltProspectiveCapture.SECURITY, GdeltProspectiveCapture.TICKER))));
    }
}
