package com.sentio.processor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.config.KafkaProducerService;
import com.sentio.model.NewsArticle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.KafkaReceiver;
import reactor.kafka.receiver.ReceiverRecord;
import reactor.kafka.receiver.ReceiverOffset;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SentimentProcessorServiceTest {

    @Mock
    private KafkaReceiver<String, String> kafkaReceiver;

    @Mock
    private KafkaProducerService kafkaProducerService;

    @Mock
    private ObjectMapper objectMapper;

    private SentimentProcessorService processor;

    @BeforeEach
    void setUp() {
        processor = new SentimentProcessorService(kafkaReceiver, kafkaProducerService, objectMapper);
        // Mock kafkaReceiver.receive() to return empty Flux so start() doesn't NPE
        when(kafkaReceiver.receive()).thenReturn(Flux.empty());
    }

    @Test
    void processRecord_successfulProcessing_acknowledgesOnce() throws Exception {
        ReceiverRecord<String, String> record = mock(ReceiverRecord.class);
        ReceiverOffset offset = mock(ReceiverOffset.class);
        when(record.key()).thenReturn("AAPL");
        when(record.value()).thenReturn("{\"title\":\"Apple beats earnings\"}");
        when(record.receiverOffset()).thenReturn(offset);

        NewsArticle article = NewsArticle.builder()
                .title("Apple beats earnings")
                .build();

        doReturn(article).when(objectMapper).readValue("{\"title\":\"Apple beats earnings\"}", NewsArticle.class);
        when(kafkaProducerService.send(any(), any(), any())).thenReturn(Mono.empty());

        Mono<Void> result = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                processor, "processRecord", record);

        assertThat(result.block(Duration.ofMinutes(1))).isNull();

        verify(offset, times(1)).acknowledge();
    }

    @Test
    void processRecord_publishRetryExhaustionDeadLettersOnceThenAcknowledges() throws Exception {
        ReceiverRecord<String, String> record = mock(ReceiverRecord.class);
        ReceiverOffset offset = mock(ReceiverOffset.class);
        when(record.key()).thenReturn("AAPL");
        when(record.value()).thenReturn("{\"title\":\"Apple beats earnings\"}");
        when(record.receiverOffset()).thenReturn(offset);

        NewsArticle article = NewsArticle.builder()
                .title("Apple beats earnings")
                .build();

        doReturn(article).when(objectMapper).readValue("{\"title\":\"Apple beats earnings\"}", NewsArticle.class);
        AtomicInteger publishAttempts = new AtomicInteger();
        when(kafkaProducerService.send(any(), any(), any()))
                .thenReturn(Mono.defer(() -> {
                    publishAttempts.incrementAndGet();
                    return Mono.error(new RuntimeException("kafka down"));
                }));
        when(kafkaProducerService.sendSerialized(any(), any(), any()))
                .thenReturn(Mono.empty());

        Mono<Void> result = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                processor, "processRecord", record);

        assertThat(result.block(Duration.ofSeconds(10))).isNull();

        // Three retries means the deferred publish operation runs four times.
        assertThat(publishAttempts).hasValue(4);
        verify(kafkaProducerService, times(1)).send(any(), any(), any());
        verify(kafkaProducerService, times(1)).sendSerialized(eq("raw-news-dlq"), eq("AAPL"), any());
        verify(offset, times(1)).acknowledge();
    }

    @Test
    void processRecord_malformedJsonDeadLettersAndAcknowledgesOnce() throws Exception {
        ReceiverRecord<String, String> record = mock(ReceiverRecord.class);
        ReceiverOffset offset = mock(ReceiverOffset.class);
        when(record.key()).thenReturn("AAPL");
        when(record.value()).thenReturn("{invalid json");
        when(record.receiverOffset()).thenReturn(offset);

        doThrow(new RuntimeException("malformed json"))
                .when(objectMapper).readValue("{invalid json", NewsArticle.class);
        when(kafkaProducerService.sendSerialized(any(), any(), any())).thenReturn(Mono.empty());

        Mono<Void> result = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                processor, "processRecord", record);

        assertThat(result.block(Duration.ofMinutes(1))).isNull();

        verify(offset, times(1)).acknowledge();
        verify(kafkaProducerService, times(1)).sendSerialized(eq("raw-news-dlq"), eq("AAPL"), eq("{invalid json"));
        verify(kafkaProducerService, never()).send(any(), any(), any());
    }

    @Test
    void processRecord_dlqPublishFailureDoesNotAcknowledge() throws Exception {
        ReceiverRecord<String, String> record = mock(ReceiverRecord.class);
        ReceiverOffset offset = mock(ReceiverOffset.class);
        when(record.key()).thenReturn("AAPL");
        when(record.value()).thenReturn("{invalid json");
        when(record.receiverOffset()).thenReturn(offset);
        doThrow(new RuntimeException("malformed json"))
                .when(objectMapper).readValue("{invalid json", NewsArticle.class);
        when(kafkaProducerService.sendSerialized(eq("raw-news-dlq"), eq("AAPL"), eq("{invalid json")))
                .thenReturn(Mono.error(new RuntimeException("DLQ unavailable")));

        Mono<Void> result = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                processor, "processRecord", record);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> result.block(Duration.ofSeconds(5)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("DLQ unavailable");

        verify(kafkaProducerService, times(1))
                .sendSerialized(eq("raw-news-dlq"), eq("AAPL"), eq("{invalid json"));
        verify(offset, never()).acknowledge();
    }

    @Test
    void start_andStop_lifecycleDoesNotThrow() throws Exception {
        // Invoke @PostConstruct start() — kafkaReceiver.receive() returns empty Flux
        java.lang.reflect.Method start = SentimentProcessorService.class.getDeclaredMethod("bootstrap");
        start.setAccessible(true);
        start.invoke(processor);

        Thread.sleep(200);

        // Invoke @PreDestroy stop()
        java.lang.reflect.Method stop = SentimentProcessorService.class.getDeclaredMethod("stop");
        stop.setAccessible(true);
        stop.invoke(processor);
    }
}
