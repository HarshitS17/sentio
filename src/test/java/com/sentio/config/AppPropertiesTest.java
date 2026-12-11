package com.sentio.config;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AppPropertiesTest {
    @Test
    void unverifiedYahooPollingCannotBeEnabledByEnvironmentFlag() {
        AppProperties properties = new AppProperties();
        properties.setExternalPollingEnabled(true);
        properties.setTickers(List.of("AAPL"));
        assertThatThrownBy(properties::applyOverridesAndValidate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("collection rights");
    }

    @Test
    void tickerKeyedFeedsAreIndependentOfTickerListOrder() {
        AppProperties properties = new AppProperties();
        properties.setTickers(List.of("MSFT", "AAPL"));
        properties.setRssFeedsByTicker(Map.of("AAPL", "https://example.test/aapl",
                "MSFT", "https://example.test/msft"));
        properties.applyOverridesAndValidate();
        assertThat(properties.getRssFeedsByTicker().get("AAPL")).isEqualTo("https://example.test/aapl");
    }

    @Test
    void untrackedFeedCannotMasqueradeAsSupportedTicker() {
        AppProperties properties = new AppProperties();
        properties.setTickers(List.of("AAPL"));
        properties.setRssFeedsByTicker(Map.of("RELIANCE", "https://example.test/india"));
        assertThatThrownBy(properties::applyOverridesAndValidate).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void legacyDeploymentOverrideStillMapsExistingUsFeeds() {
        AppProperties properties = new AppProperties();
        properties.setTickers(List.of("AAPL", "MSFT"));
        properties.setRssFeedsOverride("https://example.test/aapl,https://example.test/msft");
        properties.applyOverridesAndValidate();
        assertThat(properties.getRssFeedsByTicker()).containsEntry("AAPL", "https://example.test/aapl")
                .containsEntry("MSFT", "https://example.test/msft");
    }
}
