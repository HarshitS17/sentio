package com.sentio.processor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sentio.config.KafkaProducerService;
import com.sentio.model.PriceTick;
import com.sentio.repository.PriceHistoryStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.ReceiverOffset;
import reactor.kafka.receiver.ReceiverRecord;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PriceHistoryConsumerTest {
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final PriceHistoryStore store = mock(PriceHistoryStore.class);
    private final PriceHistoryConsumer consumer = new PriceHistoryConsumer(
            mapper, store, mock(KafkaProducerService.class), mock(KafkaProperties.class));

    @Test
    void validEventIsPersisted() throws Exception {
        PriceTick tick = PriceTick.builder().ticker("AAPL").regularMarketPrice(100.0)
                .regularMarketChange(1.0).regularMarketChangePercent(1.0)
                .regularMarketVolume(1000).fetchedAt(Instant.parse("2026-01-01T10:00:00Z")).build();
        String payload = mapper.writeValueAsString(tick);
        when(store.save(eq("AAPL"), eq(payload), any())).thenReturn(Mono.just(true));
        consumer.processPayload("AAPL", payload).block();
        verify(store).save(eq("AAPL"), eq(payload), any());
    }

    @Test
    void invalidAndMismatchedEventsNeverReachStore() {
        String invalid = "{\"ticker\":\"AAPL\",\"regularMarketPrice\":0}";
        assertThrows(IllegalArgumentException.class, () -> consumer.processPayload("AAPL", invalid).block());
        assertThrows(IllegalArgumentException.class, () -> consumer.processPayload("MSFT", invalid).block());
        verifyNoInteractions(store);
    }

    @Test
    void databaseFailureIsPropagatedSoRecordCannotBeAcknowledgedAsSuccessful() throws Exception {
        PriceTick tick = PriceTick.builder().ticker("AAPL").regularMarketPrice(100.0)
                .regularMarketChange(1.0).regularMarketChangePercent(1.0)
                .regularMarketVolume(1000).fetchedAt(Instant.parse("2026-01-01T10:00:00Z")).build();
        String payload = mapper.writeValueAsString(tick);
        when(store.save(eq("AAPL"), eq(payload), any()))
                .thenReturn(Mono.error(new IllegalStateException("database down")));
        assertThrows(IllegalStateException.class,
                () -> consumer.processPayload("AAPL", payload).block());
    }

    @Test
    void replayIdentityUsesFullPayloadAndTicker() {
        String first = PriceHistoryStore.eventId("AAPL", "{\"price\":100}");
        org.assertj.core.api.Assertions.assertThat(first)
                .isEqualTo(PriceHistoryStore.eventId("AAPL", "{\"price\":100}"))
                .isNotEqualTo(PriceHistoryStore.eventId("AAPL", "{\"price\":101}"))
                .isNotEqualTo(PriceHistoryStore.eventId("MSFT", "{\"price\":100}"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void acknowledgesOnlyAfterDurableSaveCompletes() throws Exception {
        PriceTick tick = PriceTick.builder().ticker("AAPL").regularMarketPrice(100)
                .regularMarketChange(1).regularMarketChangePercent(1).regularMarketVolume(1000)
                .fetchedAt(Instant.parse("2026-01-01T10:00:00Z")).build();
        String payload = mapper.writeValueAsString(tick);
        ReceiverRecord<String, String> record = mock(ReceiverRecord.class);
        ReceiverOffset offset = mock(ReceiverOffset.class);
        when(record.key()).thenReturn("AAPL");
        when(record.value()).thenReturn(payload);
        when(record.receiverOffset()).thenReturn(offset);
        when(store.save(eq("AAPL"), eq(payload), any()))
                .thenReturn(Mono.defer(() -> {
                    verify(offset, never()).acknowledge();
                    return Mono.just(true);
                }));
        Mono<Void> processing = ReflectionTestUtils.invokeMethod(consumer, "processRecord", record);
        processing.block();
        verify(offset).acknowledge();
    }

    @Test
    @SuppressWarnings("unchecked")
    void failedDlqPublishLeavesOriginalOffsetUnacknowledged() {
        KafkaProducerService failingProducer = mock(KafkaProducerService.class);
        PriceHistoryConsumer subject = new PriceHistoryConsumer(mapper, store, failingProducer,
                mock(KafkaProperties.class));
        ReceiverRecord<String, String> record = mock(ReceiverRecord.class);
        ReceiverOffset offset = mock(ReceiverOffset.class);
        when(record.key()).thenReturn("AAPL");
        when(record.value()).thenReturn("invalid-price-event");
        when(record.receiverOffset()).thenReturn(offset);
        when(failingProducer.sendSerialized("price-tick-dlq", "AAPL", "invalid-price-event"))
                .thenReturn(Mono.error(new IllegalStateException("DLQ unavailable")));
        Mono<Void> processing = ReflectionTestUtils.invokeMethod(subject, "processRecord", record);
        assertThrows(IllegalStateException.class, processing::block);
        verify(offset, never()).acknowledge();
        verify(failingProducer, times(1)).sendSerialized("price-tick-dlq", "AAPL", "invalid-price-event");
    }
}
