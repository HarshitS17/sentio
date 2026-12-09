package com.sentio.scraper;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.config.AppProperties;
import com.sentio.config.KafkaProducerService;
import com.sentio.model.PriceTick;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClient.RequestHeadersSpec;
import org.springframework.web.reactive.function.client.WebClient.RequestHeadersUriSpec;
import org.springframework.web.reactive.function.client.WebClient.ResponseSpec;
import reactor.core.publisher.Mono;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class YahooPricePollerTest {

    @Mock
    private AppProperties appProperties;

    @Mock
    private KafkaProducerService kafkaProducerService;

    @Mock
    private PriceStore priceStore;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private WebClient webClient;

    @Mock
    private WebClient.Builder webClientBuilder;

    @Mock
    private RequestHeadersUriSpec requestHeadersUriSpec;

    @Mock
    private RequestHeadersSpec requestHeadersSpec;

    @Mock
    private ResponseSpec responseSpec;

    private YahooPricePoller poller;

    @BeforeEach
    void setUp() {
        when(webClientBuilder.baseUrl(anyString())).thenReturn(webClientBuilder);
        when(webClientBuilder.build()).thenReturn(webClient);
        poller = new YahooPricePoller(
                appProperties, kafkaProducerService, priceStore,
                webClientBuilder, objectMapper);
        when(appProperties.getTickers()).thenReturn(java.util.List.of("AAPL"));
        when(appProperties.getPricePollIntervalSeconds()).thenReturn(60);
    }

    @Test
    void pollTicker_httpFailureIsHandledAndSkipped() throws Exception {
        stubResponse(Mono.error(new RuntimeException("temporary network error")));

        Mono<Void> result = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                poller, "pollTicker", "AAPL");

        assertThat(await(result, 10, TimeUnit.SECONDS)).isNull();

        // This poll attempt is skipped; the next scheduled interval can try again.
        verify(responseSpec, times(1)).bodyToMono(String.class);
        verify(kafkaProducerService, never()).send(any(), any(), any());
        verify(priceStore, never()).save(anyString(), any());
    }

    @Test
    void pollTicker_responseParseFailureIsHandledAndSkipped() throws Exception {
        stubResponse(Mono.just("not-json"));
        when(objectMapper.readTree("not-json")).thenThrow(new RuntimeException("invalid JSON"));

        Mono<Void> result = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                poller, "pollTicker", "AAPL");

        assertThat(await(result, 10, TimeUnit.SECONDS)).isNull();

        verify(objectMapper, times(1)).readTree("not-json");
        verify(kafkaProducerService, never()).send(any(), any(), any());
        verify(priceStore, never()).save(anyString(), any());
    }

    @Test
    void pollTicker_missingPriceDoesNotPublishFabricatedZero() throws Exception {
        String body = """
                {"chart":{"result":[{"meta":{"regularMarketChange":1.2,
                "regularMarketChangePercent":0.5,"regularMarketVolume":1000}}]}}
                """;
        stubResponse(Mono.just(body));
        when(objectMapper.readTree(body)).thenReturn(new ObjectMapper().readTree(body));

        Mono<Void> result = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                poller, "pollTicker", "AAPL");

        assertThat(await(result, 10, TimeUnit.SECONDS)).isNull();
        verify(kafkaProducerService, never()).send(any(), any(), any());
        verify(priceStore, never()).save(anyString(), any());
    }

    @Test
    void validPriceStillPublishesKafkaAndUpdatesRedisLatestValue() throws Exception {
        String body = """
                {"chart":{"result":[{"meta":{"regularMarketPrice":100.0,
                "regularMarketChange":1.0,"regularMarketChangePercent":1.0,
                "regularMarketVolume":1000}}]}}
                """;
        stubResponse(Mono.just(body));
        when(objectMapper.readTree(body)).thenReturn(new ObjectMapper().readTree(body));
        when(kafkaProducerService.send(eq("price-tick"), eq("AAPL"), any(PriceTick.class)))
                .thenReturn(Mono.empty());
        when(priceStore.save(eq("AAPL"), any(PriceTick.class))).thenReturn(Mono.just(true));

        Mono<Void> result = (Mono<Void>) ReflectionTestUtils.invokeMethod(poller, "pollTicker", "AAPL");
        assertThat(await(result, 10, TimeUnit.SECONDS)).isNull();
        org.mockito.InOrder order = inOrder(kafkaProducerService, priceStore);
        order.verify(kafkaProducerService).send(eq("price-tick"), eq("AAPL"), any(PriceTick.class));
        order.verify(priceStore).save(eq("AAPL"), any(PriceTick.class));
    }

    @Test
    void start_andStop_lifecycleDoesNotThrow() throws Exception {
        when(appProperties.getTickers()).thenReturn(java.util.List.of());
        // Invoke @PostConstruct start() via reflection
        java.lang.reflect.Method start = YahooPricePoller.class.getDeclaredMethod("start");
        start.setAccessible(true);
        start.invoke(poller);

        // Wait briefly for the interval to fire once
        Thread.sleep(500);

        // Invoke @PreDestroy stop()
        java.lang.reflect.Method stop = YahooPricePoller.class.getDeclaredMethod("stop");
        stop.setAccessible(true);
        stop.invoke(poller);
    }

    private static <T> T await(Mono<T> mono, long timeout, TimeUnit unit) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<T> resultRef = new AtomicReference<>();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        mono.subscribe(
                v -> { resultRef.set(v); latch.countDown(); },
                e -> { errorRef.set(e); latch.countDown(); },
                () -> latch.countDown()
        );
        assertThat(latch.await(timeout, unit)).isTrue();
        assertThat(errorRef.get()).isNull();
        return resultRef.get();
    }

    private void stubResponse(Mono<String> body) {
        when(webClient.get()).thenReturn(requestHeadersUriSpec);
        when(requestHeadersUriSpec.uri(anyString(), (Object[]) any())).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.header(anyString(), anyString())).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(String.class)).thenReturn(body);
    }
}
