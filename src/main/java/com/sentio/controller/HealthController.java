package com.sentio.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Exposes real infrastructure health so the dashboard's status row reflects
 * the actual state of the pipeline rather than a hardcoded "operational".
 *
 * ── ENDPOINT ────────────────────────────────────────────────────────────────
 *   GET /api/health  →  per-dependency status, suitable for a dashboard poll
 *
 * ── WHY EACH PROBE IS DIFFERENT ──────────────────────────────────────────────
 * Redis: a real write/read round-trip. If Redis is down, every read path fails.
 *
 * Kafka: a real produce-and-ack. describeCluster() would prove the broker is
 * reachable but not that produces succeed, and produces are what Sentio relies
 * on. The record carries an empty value and lands on a throwaway probe topic
 * nothing consumes, so it costs one message and nothing else.
 *
 * Each probe is wrapped in a timeout because a hung dependency would otherwise
 * hang the endpoint and make the dashboard's own health check useless.
 */
@Slf4j
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class HealthController {

    private final ReactiveRedisTemplate<String, String> redisTemplate;
    private final KafkaTemplate<String, String> kafkaTemplate;

    /** Don't let one slow dependency stall the whole health response. */
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(3);

    /**
     * Topic used only for the liveness probe. Declared here rather than in
     * KafkaTopicConfig because it is not part of the business pipeline.
     */
    private static final String PROBE_TOPIC = "health-probe";

    /**
     * Redis liveness via a real write/read round-trip.
     *
     * We go through the ReactiveRedisTemplate rather than reaching for a
     * connection factory directly: the factory interface differs between Spring
     * Data Redis major versions, while the template's Mono API is stable.
     * A successful SET/GET against a scratch key proves the whole
     * client → connection-pool → server path is alive.
     */
    private Mono<Map<String, Object>> probeRedis() {
        String probeKey = "health:probe";
        return redisTemplate.opsForValue()
                .set(probeKey, "ok", Duration.ofSeconds(30))
                .then(redisTemplate.opsForValue().get(probeKey))
                .map(ignored -> "operational")
                .timeout(PROBE_TIMEOUT)
                .onErrorResume(e -> {
                    log.warn("[Health] Probe 'redis' failed: {}", e.getMessage());
                    return Mono.just("unreachable");
                })
                .map(status -> component("redis", status));
    }

    /**
     * Kafka liveness via a real produce-and-ack.
     *
     * describeCluster() would prove the broker is reachable but not that
     * produces succeed — and produces are exactly what Sentio depends on.
     * The record carries an empty value and lands on a throwaway probe topic
     * that nothing consumes, so the cost is one message.
     */
    private Mono<Map<String, Object>> probeKafka() {
        return Mono.fromFuture(kafkaTemplate.send(PROBE_TOPIC, "probe", "")
                        .toCompletableFuture())
                .map(ignored -> "operational")
                .timeout(PROBE_TIMEOUT)
                .onErrorResume(e -> {
                    log.warn("[Health] Probe 'kafka' failed: {}", e.getMessage());
                    return Mono.just("unreachable");
                })
                .map(status -> component("kafka", status));
    }

    /** Uniform per-dependency shape used throughout the response. */
    private Map<String, Object> component(String name, String status) {
        Map<String, Object> component = new LinkedHashMap<>();
        component.put("name", name);
        component.put("status", status);
        return component;
    }

    @GetMapping("/health")
    public Mono<ResponseEntity<Map<String, Object>>> health() {
        return Mono.zip(probeRedis(), probeKafka())
                .map(results -> {
                    Map<String, Object> redis = results.getT1();
                    Map<String, Object> kafka = results.getT2();

                    boolean allUp = isOperational(redis) && isOperational(kafka);

                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("status", allUp ? "operational" : "degraded");
                    body.put("timestamp", Instant.now().toString());
                    // LinkedHashMap preserves insertion order, so the dashboard
                    // can render this list without re-sorting.
                    body.put("components", List.of(redis, kafka));

                    // 503 when degraded lets an uptime monitor notice, even though
                    // the body is still fully parsed by the browser.
                    return ResponseEntity
                            .status(allUp ? 200 : 503)
                            .body(body);
                });
    }

    private boolean isOperational(Map<String, Object> component) {
        return "operational".equals(component.get("status"));
    }
}
