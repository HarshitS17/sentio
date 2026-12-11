package com.sentio.processor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.config.KafkaProducerService;
import com.sentio.model.SentimentResult;
import com.sentio.repository.NewsArticleStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.data.redis.core.ReactiveListOperations;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.KafkaReceiver;
import reactor.kafka.receiver.ReceiverRecord;
import reactor.kafka.receiver.ReceiverOffset;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SentimentAggregatorTest {

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private ReactiveRedisTemplate<String, String> redisTemplate;

    @Mock
    private ReactiveListOperations<String, String> listOps;

    @Mock
    private ReactiveValueOperations<String, String> valueOps;

    @Mock
    private KafkaProperties kafkaProperties;

    @Mock
    private KafkaProducerService kafkaProducerService;

    @Mock
    private NewsArticleStore newsArticleStore;

    private SentimentAggregator aggregator;

    @BeforeEach
    void setUp() {
        aggregator = new SentimentAggregator(objectMapper, redisTemplate, kafkaProperties, kafkaProducerService, newsArticleStore);

        Map<String, Object> props = new HashMap<>();
        when(kafkaProperties.buildConsumerProperties()).thenReturn(props);

        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(listOps.range(anyString(), anyLong(), anyLong())).thenReturn(Flux.empty());
        when(kafkaProducerService.sendSerialized(any(), any(), any())).thenReturn(Mono.empty());
        when(newsArticleStore.saveIfAbsent(any())).thenReturn(Mono.just(true));
    }

    @Test
    void processRecord_successfulProcessing_acknowledgesOnce() throws Exception {
        ReceiverRecord<String, String> record = mock(ReceiverRecord.class);
        ReceiverOffset offset = mock(ReceiverOffset.class);
        when(record.key()).thenReturn("AAPL");
        when(record.value()).thenReturn(
                "{\"ticker\":\"AAPL\",\"headline\":\"Test\",\"compound\":0.5,\"label\":\"POSITIVE\",\"timestamp\":\"2026-01-01T00:00:00Z\"}");
        when(record.receiverOffset()).thenReturn(offset);

        SentimentResult result = SentimentResult.builder()
                .ticker("AAPL")
                .headline("Test")
                .compound(0.5f)
                .label(com.sentio.model.SentimentLabel.POSITIVE)
                .timestamp(java.time.Instant.now())
                .build();

        doReturn(result).when(objectMapper).readValue(anyString(), eq(SentimentResult.class));
        doReturn("result-json").when(objectMapper).writeValueAsString(result);
        doReturn("snapshot-json").when(objectMapper).writeValueAsString(any(com.sentio.model.SentimentSnapshot.class));
        when(listOps.leftPush(anyString(), anyString())).thenReturn(Mono.just(1L));
        when(listOps.trim(anyString(), any(Integer.class), any(Integer.class))).thenReturn(Mono.just(true));
        when(listOps.range(anyString(), anyLong(), anyLong()))
                .thenReturn(Flux.just(
                        "{\"ticker\":\"AAPL\",\"headline\":\"Test\",\"compound\":0.5,\"label\":\"POSITIVE\",\"timestamp\":\"2026-01-01T00:00:00Z\"}"));
        when(valueOps.set(anyString(), anyString(), any(Duration.class))).thenReturn(Mono.just(true));
        when(listOps.remove(anyString(), anyLong(), anyString())).thenReturn(Mono.just(0L));

        Mono<Void> aggResult = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                aggregator, "processRecord", record);

        assertThat(aggResult.block(Duration.ofMinutes(1))).isNull();

        verify(offset, times(1)).acknowledge();
    }

    @Test
    void processRecord_redisFailureAfterRetries_acknowledgesOnce() throws Exception {
        ReceiverRecord<String, String> record = mock(ReceiverRecord.class);
        ReceiverOffset offset = mock(ReceiverOffset.class);
        when(record.key()).thenReturn("AAPL");
        when(record.value()).thenReturn(
                "{\"ticker\":\"AAPL\",\"headline\":\"Test\",\"compound\":0.5,\"label\":\"POSITIVE\",\"timestamp\":\"2026-01-01T00:00:00Z\"}");
        when(record.receiverOffset()).thenReturn(offset);

        SentimentResult result = SentimentResult.builder()
                .ticker("AAPL")
                .headline("Test")
                .compound(0.5f)
                .label(com.sentio.model.SentimentLabel.POSITIVE)
                .timestamp(java.time.Instant.now())
                .build();

        doReturn(result).when(objectMapper).readValue(anyString(), eq(SentimentResult.class));
        doReturn("result-json").when(objectMapper).writeValueAsString(result);
        when(listOps.remove(anyString(), anyLong(), anyString())).thenReturn(Mono.just(0L));
        // Redis always fails — the original is acknowledged only after DLQ publish succeeds.
        when(listOps.leftPush(anyString(), anyString()))
                .thenReturn(Mono.error(new RuntimeException("redis down")));
        when(kafkaProducerService.sendSerialized(any(), any(), any())).thenReturn(Mono.empty());

        Mono<Void> aggResult = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                aggregator, "processRecord", record);

        assertThat(aggResult.block(Duration.ofMinutes(1))).isNull();

        // 1 original + 3 retries = 4 attempts on leftPush
        verify(listOps, times(4)).leftPush(anyString(), anyString());
        // Ack called exactly once despite the failure (prevents poison pill)
        verify(offset, times(1)).acknowledge();
    }

    @Test
    void processRecord_malformedJson_acknowledgesOnce() throws Exception {
        ReceiverRecord<String, String> record = mock(ReceiverRecord.class);
        ReceiverOffset offset = mock(ReceiverOffset.class);
        when(record.key()).thenReturn("AAPL");
        when(record.value()).thenReturn("{invalid json");
        when(record.receiverOffset()).thenReturn(offset);

        doThrow(new RuntimeException("malformed json"))
                .when(objectMapper).readValue("{invalid json", SentimentResult.class);
        when(kafkaProducerService.sendSerialized(any(), any(), any())).thenReturn(Mono.empty());

        Mono<Void> aggResult = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                aggregator, "processRecord", record);

        assertThat(aggResult.block(Duration.ofMinutes(1))).isNull();

        verify(offset, times(1)).acknowledge();
    }

    @Test
    void processRecord_databaseFailureRetriesThenDeadLettersWithoutUpdatingRedis() throws Exception {
        ReceiverRecord<String, String> record = mock(ReceiverRecord.class);
        ReceiverOffset offset = mock(ReceiverOffset.class);
        when(record.key()).thenReturn("AAPL");
        when(record.value()).thenReturn("{\"ticker\":\"AAPL\",\"headline\":\"Test\",\"compound\":0.5,\"label\":\"POSITIVE\",\"timestamp\":\"2026-01-01T00:00:00Z\"}");
        when(record.receiverOffset()).thenReturn(offset);
        SentimentResult result = SentimentResult.builder().ticker("AAPL").headline("Test")
                .compound(0.5f).label(com.sentio.model.SentimentLabel.POSITIVE)
                .timestamp(java.time.Instant.parse("2026-01-01T00:00:00Z")).build();
        doReturn(result).when(objectMapper).readValue(anyString(), eq(SentimentResult.class));
        when(newsArticleStore.saveIfAbsent(any())).thenReturn(Mono.error(new RuntimeException("database down")));

        Mono<Void> outcome = (Mono<Void>) ReflectionTestUtils.invokeMethod(aggregator, "processRecord", record);
        outcome.block(Duration.ofSeconds(5));

        verify(newsArticleStore, times(4)).saveIfAbsent(any());
        verify(redisTemplate, never()).opsForList();
        verify(kafkaProducerService).sendSerialized(eq("sentiment-out-dlq"), eq("AAPL"), any());
        verify(offset).acknowledge();
    }

    @Test
    void duplicateKafkaDeliveryUpsertsSameArticleAndReplacesItsRedisWindowEntry() throws Exception {
        ReceiverRecord<String, String> record = mock(ReceiverRecord.class);
        ReceiverOffset offset = mock(ReceiverOffset.class);
        when(record.key()).thenReturn("AAPL");
        when(record.value()).thenReturn("article-json");
        when(record.receiverOffset()).thenReturn(offset);
        SentimentResult result = SentimentResult.builder().articleId("a".repeat(64)).ticker("AAPL")
                .headline("Same headline").compound(0.4f).label(com.sentio.model.SentimentLabel.POSITIVE)
                .timestamp(java.time.Instant.parse("2026-11-04T10:00:00Z"))
                .ingestedAt(java.time.Instant.parse("2026-11-04T09:59:00Z")).build();
        String oldWindowEntry = "existing-article-json";
        doReturn(result).when(objectMapper).readValue("article-json", SentimentResult.class);
        doReturn(result).when(objectMapper).readValue("current-article-json", SentimentResult.class);
        doReturn("current-article-json").when(objectMapper).writeValueAsString(result);
        doReturn("snapshot-json").when(objectMapper).writeValueAsString(any(com.sentio.model.SentimentSnapshot.class));
        doReturn(result).when(objectMapper).readValue(oldWindowEntry, SentimentResult.class);
        when(listOps.range("results:AAPL", 0L, -1L)).thenReturn(Flux.just(oldWindowEntry));
        when(listOps.remove("results:AAPL", 0L, oldWindowEntry)).thenReturn(Mono.just(1L));
        when(listOps.leftPush("results:AAPL", "current-article-json")).thenReturn(Mono.just(1L));
        when(listOps.trim("results:AAPL", 0L, 49L)).thenReturn(Mono.just(true));
        when(listOps.range("results:AAPL", 0L, 49L)).thenReturn(Flux.just("current-article-json"));
        when(valueOps.set(anyString(), anyString(), any(Duration.class))).thenReturn(Mono.just(true));

        Mono<Void> outcome = (Mono<Void>) ReflectionTestUtils.invokeMethod(aggregator, "processRecord", record);
        outcome.block(Duration.ofSeconds(5));
        outcome = (Mono<Void>) ReflectionTestUtils.invokeMethod(aggregator, "processRecord", record);
        outcome.block(Duration.ofSeconds(5));

        verify(newsArticleStore, times(2)).saveIfAbsent(argThat(saved -> saved.getArticleId().equals("a".repeat(64))));
        verify(listOps, times(2)).remove("results:AAPL", 0L, oldWindowEntry);
        verify(offset, times(2)).acknowledge();
    }

    @Test
    void start_andStop_lifecycleDoesNotThrow() throws Exception {
        java.lang.reflect.Method start = SentimentAggregator.class.getDeclaredMethod("start");
        start.setAccessible(true);
        start.invoke(aggregator);

        Thread.sleep(200);

        java.lang.reflect.Method stop = SentimentAggregator.class.getDeclaredMethod("stop");
        stop.setAccessible(true);
        stop.invoke(aggregator);
    }
}
