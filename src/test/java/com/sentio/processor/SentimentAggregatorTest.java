package com.sentio.processor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.config.KafkaProducerService;
import com.sentio.model.SentimentResult;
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

    private SentimentAggregator aggregator;

    @BeforeEach
    void setUp() {
        aggregator = new SentimentAggregator(objectMapper, redisTemplate, kafkaProperties, kafkaProducerService);

        Map<String, Object> props = new HashMap<>();
        when(kafkaProperties.buildConsumerProperties()).thenReturn(props);

        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(kafkaProducerService.sendSerialized(any(), any(), any())).thenReturn(Mono.empty());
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
        when(listOps.range(anyString(), any(Integer.class), any(Integer.class)))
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
