package com.sentio;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.sentio.processor.PriceHistoryConsumer;
import com.sentio.processor.SentimentProcessorService;
import com.sentio.processor.SentimentAggregator;
import com.sentio.scraper.RssScraper;
import com.sentio.scraper.YahooPricePoller;

@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "spring.kafka.admin.auto-create=false",
        "spring.r2dbc.username=test-user",
        "spring.r2dbc.password=test-password"
})
class SentioApplicationTests {

    @MockitoBean PriceHistoryConsumer priceHistoryConsumer;
    @MockitoBean SentimentProcessorService sentimentProcessorService;
    @MockitoBean SentimentAggregator sentimentAggregator;
    @MockitoBean RssScraper rssScraper;
    @MockitoBean YahooPricePoller yahooPricePoller;

    @Test
    void contextLoads() {
    }

}
