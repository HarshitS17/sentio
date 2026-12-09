package com.sentio.processor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.config.KafkaProducerService;
import com.sentio.model.PriceTick;
import com.sentio.repository.PriceHistoryStore;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.stereotype.Service;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.kafka.receiver.KafkaReceiver;
import reactor.kafka.receiver.ReceiverOptions;
import reactor.kafka.receiver.ReceiverRecord;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Persists the existing price-tick stream independently of the latest-value Redis cache. */
@Slf4j
@Service
@RequiredArgsConstructor
public class PriceHistoryConsumer {
    private final ObjectMapper objectMapper;
    private final PriceHistoryStore store;
    private final KafkaProducerService producer;
    private final KafkaProperties kafkaProperties;
    private Disposable subscription;

    @PostConstruct
    public synchronized void start() {
        if (subscription != null && !subscription.isDisposed()) return;
        Map<String, Object> properties = kafkaProperties.buildConsumerProperties();
        properties.put("group.id", "sentio-price-history");
        ReceiverOptions<String, String> options = ReceiverOptions.<String, String>create(properties)
                .subscription(List.of("price-tick"));
        subscription = KafkaReceiver.create(options).receive()
                .concatMap(this::processRecord)
                // A failed DLQ publish leaves the source offset unacknowledged.
                // Bound stream restarts so a persistent outage requires operator
                // intervention rather than an invisible infinite retry loop.
                .retryWhen(Retry.backoff(5, Duration.ofSeconds(1))
                        .maxBackoff(Duration.ofSeconds(10)))
                .subscribe(ignored -> {}, error -> log.error("Price history consumer stopped", error));
    }

    @PreDestroy
    public synchronized void stop() {
        if (subscription != null) subscription.dispose();
    }

    private Mono<Void> processRecord(ReceiverRecord<String, String> record) {
        String ticker = record.key();
        String payload = record.value();
        return processPayload(ticker, payload)
                .retryWhen(Retry.backoff(3, Duration.ofMillis(100)))
                .doOnSuccess(ignored -> record.receiverOffset().acknowledge())
                .onErrorResume(error -> {
                    log.error("Price event failed; routing to DLQ ticker={}", ticker, error);
                    return producer.sendSerialized("price-tick-dlq", ticker, payload)
                            .doOnSuccess(ignored -> record.receiverOffset().acknowledge());
                });
    }

    Mono<Void> processPayload(String ticker, String payload) {
        return Mono.fromCallable(() -> objectMapper.readValue(payload, PriceTick.class))
                .flatMap(tick -> {
                    if (ticker == null || !ticker.matches("[A-Z][A-Z0-9.-]{0,9}")
                            || !ticker.equals(tick.getTicker()) || tick.getFetchedAt() == null
                            || !Double.isFinite(tick.getRegularMarketPrice())
                            || tick.getRegularMarketPrice() <= 0
                            || !Double.isFinite(tick.getRegularMarketChange())
                            || !Double.isFinite(tick.getRegularMarketChangePercent())
                            || tick.getRegularMarketVolume() < 0) {
                        return Mono.error(new IllegalArgumentException("Invalid price-tick event"));
                    }
                    return store.save(ticker, payload, tick).then();
                });
    }
}
