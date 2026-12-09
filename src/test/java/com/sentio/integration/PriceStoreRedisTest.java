package com.sentio.integration;

import com.sentio.config.RedisConfig;
import com.sentio.model.PriceTick;
import com.sentio.scraper.PriceStore;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class PriceStoreRedisTest {
    @Test
    void latestPriceIsOverwrittenAndExpires() throws Exception {
        try (GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379)) {
            redis.start();
            LettuceConnectionFactory connection = new LettuceConnectionFactory(redis.getHost(), redis.getMappedPort(6379));
            connection.afterPropertiesSet();
            try {
                RedisConfig config = new RedisConfig();
                PriceStore store = new PriceStore(config.priceTickRedisTemplate(connection, config.objectMapper()));
                Instant time = Instant.parse("2026-11-01T10:00:00Z");
                PriceTick first = tick(100, time);
                PriceTick second = tick(101, time.plusSeconds(60));
                assertThat(store.save("AAPL", first).block()).isTrue();
                assertThat(store.get("AAPL").block().getRegularMarketPrice()).isEqualTo(100);
                assertThat(store.save("AAPL", second).block()).isTrue();
                assertThat(store.get("AAPL").block().getRegularMarketPrice()).isEqualTo(101);
                assertThat(store.get("AAPL").block().getFetchedAt()).isEqualTo(second.getFetchedAt());
                var ttl = redis.execInContainer("redis-cli", "TTL", "price:AAPL");
                assertThat(Long.parseLong(ttl.getStdout().trim())).isBetween(1L, 300L);
                assertThat(store.get("MSFT").block()).isNull();
            } finally {
                connection.destroy();
            }
        }
    }

    private static PriceTick tick(double price, Instant observed) {
        return PriceTick.builder().ticker("AAPL").regularMarketPrice(price)
                .regularMarketChange(1).regularMarketChangePercent(1)
                .regularMarketVolume(1000).fetchedAt(observed).build();
    }
}
