package com.sentio.market;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GdeltWebClientTest {
    @Test
    void boundedTimeoutsAndDisposableConnector() {
        var settings = new GdeltWebClient.Settings(Duration.ofSeconds(5), Duration.ofSeconds(25),
                Duration.ofSeconds(20), Duration.ofSeconds(55));
        try (var client = new GdeltWebClient(settings)) {
            assertThat(client.client()).isNotNull();
            assertThat(client.deadline()).isEqualTo(Duration.ofSeconds(55));
        }
        assertThatThrownBy(() -> new GdeltWebClient.Settings(Duration.ZERO,
                Duration.ofSeconds(25), Duration.ofSeconds(20), Duration.ofSeconds(55)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GdeltWebClient.Settings(Duration.ofSeconds(5),
                Duration.ofSeconds(25), Duration.ofSeconds(20), Duration.ofSeconds(30)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
