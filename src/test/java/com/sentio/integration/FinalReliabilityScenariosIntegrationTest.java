  package com.sentio.integration;

  import com.fasterxml.jackson.databind.ObjectMapper;
  import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
  import com.sentio.config.AppProperties;
  import com.sentio.config.KafkaProducerService;
  import com.sentio.model.NewsArticle;
  import com.sentio.model.SentimentResult;
  import com.sentio.processor.SentimentProcessorService;
  import com.sentio.scraper.RssScraper;
  import com.sun.net.httpserver.HttpServer;
  import org.apache.kafka.clients.admin.AdminClient;
  import org.apache.kafka.clients.admin.AdminClientConfig;
  import org.apache.kafka.clients.consumer.Consumer;
  import org.apache.kafka.clients.consumer.ConsumerConfig;
  import org.apache.kafka.clients.consumer.ConsumerRecord;
  import org.apache.kafka.clients.consumer.ConsumerRecords;
  import org.apache.kafka.clients.consumer.KafkaConsumer;
  import org.apache.kafka.clients.producer.ProducerConfig;
  import org.apache.kafka.common.TopicPartition;
  import org.apache.kafka.common.serialization.StringDeserializer;
  import org.apache.kafka.common.serialization.StringSerializer;
  import org.junit.jupiter.api.AfterAll;
  import org.junit.jupiter.api.BeforeAll;
  import org.junit.jupiter.api.Test;
  import org.springframework.kafka.core.DefaultKafkaProducerFactory;
  import org.springframework.kafka.core.KafkaTemplate;
  import org.springframework.kafka.test.EmbeddedKafkaBroker;
  import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;
  import org.springframework.test.util.ReflectionTestUtils;
  import reactor.kafka.receiver.KafkaReceiver;
  import reactor.kafka.receiver.ReceiverOptions;

  import java.net.InetSocketAddress;
  import java.nio.charset.StandardCharsets;
  import java.time.Duration;
  import java.util.HashMap;
  import java.util.List;
  import java.util.Map;
  import java.util.Set;
  import java.util.UUID;
  import java.util.concurrent.CompletableFuture;
  import java.util.concurrent.CountDownLatch;
  import java.util.concurrent.TimeUnit;
  import java.util.concurrent.atomic.AtomicInteger;

  import static org.assertj.core.api.Assertions.assertThat;
  import static org.mockito.ArgumentMatchers.any;
  import static org.mockito.ArgumentMatchers.eq;
  import static org.mockito.Mockito.doAnswer;
  import static org.mockito.Mockito.spy;

  /**
   * Isolated integration checks for the three remaining reliability scenarios.
   * Uses an in-process Kafka broker and loopback RSS HTTP fixture; it never uses
   * the developer's Compose services or external feeds.
   */
  class FinalReliabilityScenariosIntegrationTest {

      private static EmbeddedKafkaBroker broker;
      private static DefaultKafkaProducerFactory<String, String> producerFactory;
      private static KafkaTemplate<String, String> kafkaTemplate;
      private static ObjectMapper objectMapper;

      @BeforeAll
      static void startIsolatedKafka() {
          broker = new EmbeddedKafkaKraftBroker(1, 1);
        // Keep the in-process broker from overriding the app test's configured
        // spring.kafka.bootstrap-servers after this broker has shut down.
        broker.brokerListProperty("sentio.integration.kafka.bootstrap");
          broker.kafkaPorts(0);
          broker.afterPropertiesSet();

          Map<String, Object> producerProperties = new HashMap<>();
          producerProperties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString());
          producerProperties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
          producerProperties.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
          producerFactory = new DefaultKafkaProducerFactory<>(producerProperties);
          kafkaTemplate = new KafkaTemplate<>(producerFactory);
          objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
      }

      @AfterAll
      static void stopIsolatedKafka() {
          if (producerFactory != null) producerFactory.destroy();
          if (broker != null) broker.destroy();
      }

      @Test
      void rssFixtureIsParsedPublishedAndRepublishedAfterFailedPublish() throws Exception {
          String topic = "raw-news";
          addTopics(topic);
          AtomicInteger fetches = new AtomicInteger();
          HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
          server.createContext("/feed.xml", exchange -> {
              fetches.incrementAndGet();
              byte[] body = rssFixture().getBytes(StandardCharsets.UTF_8);
              exchange.getResponseHeaders().set("Content-Type", "application/rss+xml; charset=utf-8");
              exchange.sendResponseHeaders(200, body.length);
              try (var response = exchange.getResponseBody()) {
                  response.write(body);
              }
          });
          server.start();

          Consumer<String, String> consumer = newConsumer("rss-reader-" + UUID.randomUUID());
          consumer.subscribe(List.of(topic));

          AppProperties properties = org.mockito.Mockito.mock(AppProperties.class);
          org.mockito.Mockito.when(properties.getRssFeedsByTicker()).thenReturn(Map.of());
          org.mockito.Mockito.when(properties.getTickers()).thenReturn(List.of("AAPL"));
          KafkaTemplate<String, String> faultInjectedTemplate = spy(kafkaTemplate);
          AtomicInteger publishAttempts = new AtomicInteger();
          doAnswer(invocation -> {
              if (publishAttempts.incrementAndGet() <= 4) {
                  return CompletableFuture.failedFuture(
                          new IllegalStateException("controlled transient publish failure"));
              }
              return invocation.callRealMethod();
          }).when(faultInjectedTemplate).send(eq(topic), eq("AAPL"), any());
          KafkaProducerService producer = new KafkaProducerService(faultInjectedTemplate, objectMapper);

          RssScraper scraper = new RssScraper(properties, producer);
          String feedUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/feed.xml";
          try {
              // First poll parses the fixture but all four Kafka send attempts fail.
              scrapeOneFeed(scraper, feedUrl).blockLast(Duration.ofSeconds(10));
              assertThat(fetches).hasValue(1);
              assertThat(publishAttempts).hasValue(4);

              // The URL must be released after failure; the next poll fetches it again,
              // and the real producer publishes it into the isolated Kafka topic.
              scrapeOneFeed(scraper, feedUrl).blockLast(Duration.ofSeconds(10));
              ConsumerRecord<String, String> record = pollForRecord(consumer, Duration.ofSeconds(10));

              assertThat(fetches).hasValue(2);
              assertThat(publishAttempts).hasValue(5);
              assertThat(record).isNotNull();
              assertThat(record.topic()).isEqualTo(topic);
              assertThat(record.key()).isEqualTo("AAPL");
              NewsArticle article = objectMapper.readValue(record.value(), NewsArticle.class);
              assertThat(article.getTitle()).isEqualTo("Controlled RSS fixture: Apple reports strong growth");
              assertThat(article.getSourceUrl()).isEqualTo("http://fixture.invalid/articles/aapl-001");

              // A successful publish now marks the source URL seen.
              scrapeOneFeed(scraper, feedUrl).blockLast(Duration.ofSeconds(10));
              assertThat(fetches).hasValue(3);
              assertThat(publishAttempts).hasValue(5);
          } finally {
              consumer.close();
              server.stop(0);
          }
      }

      @Test
      void temporarySentimentPublishFailureRetriesAndPreservesSourceRecord() throws Exception {
          String sourceTopic = topic("source");
          String outputTopic = "sentiment-out";
          String dlqTopic = "raw-news-dlq";
          addTopics(sourceTopic, outputTopic, dlqTopic);
          String groupId = "processor-" + UUID.randomUUID();

          KafkaTemplate<String, String> faultInjectedTemplate = spy(kafkaTemplate);
          AtomicInteger outputAttempts = new AtomicInteger();
          doAnswer(invocation -> {
              if (outputAttempts.incrementAndGet() == 1) {
                  return CompletableFuture.failedFuture(
                          new IllegalStateException("controlled temporary Kafka publish failure"));
              }
              return invocation.callRealMethod();
          }).when(faultInjectedTemplate).send(eq("sentiment-out"), eq("AAPL"), any());
          KafkaProducerService producer = new KafkaProducerService(faultInjectedTemplate, objectMapper);

          KafkaReceiver<String, String> receiver = receiver(sourceTopic, groupId);
          SentimentProcessorService processor = new SentimentProcessorService(receiver, producer, objectMapper);
          Consumer<String, String> outputConsumer = newConsumer("sentiment-reader-" + UUID.randomUUID());
          outputConsumer.subscribe(List.of(outputTopic));
          processor.bootstrap();
          String sourceJson = objectMapper.writeValueAsString(NewsArticle.builder()
                  .title("Apple reports excellent growth and strong profits")
                  .description("controlled integration fixture")
                  .sourceUrl("fixture://source/processor-001")
                  .build());

          try {
              kafkaTemplate.send(sourceTopic, "AAPL", sourceJson).get(10, TimeUnit.SECONDS);
              ConsumerRecord<String, String> output = pollForRecord(outputConsumer, Duration.ofSeconds(15));

              assertThat(output).isNotNull();
              assertThat(output.topic()).isEqualTo(outputTopic);
              SentimentResult result = objectMapper.readValue(output.value(), SentimentResult.class);
              assertThat(result.getHeadline()).isEqualTo("Apple reports excellent growth and strong profits");
              assertThat(result.getCompound()).isGreaterThan(0.05f);
              assertThat(outputAttempts).hasValue(2);
              awaitCommittedOffset(groupId, sourceTopic, 1L, Duration.ofSeconds(15));
          } finally {
              processor.stop();
              outputConsumer.close();
          }
      }

      @Test
      void failedDlqPublishLeavesSourceUncommittedAndRedeliversAfterRecovery() throws Exception {
          String sourceTopic = topic("bad-source");
          String dlqTopic = "raw-news-dlq";
          addTopics(sourceTopic, dlqTopic);
          String groupId = "dlq-processor-" + UUID.randomUUID();

          KafkaTemplate<String, String> faultInjectedTemplate = spy(kafkaTemplate);
          AtomicInteger dlqAttempts = new AtomicInteger();
          CountDownLatch firstFailure = new CountDownLatch(1);
          CountDownLatch recoveryAttempt = new CountDownLatch(1);
          CountDownLatch allowRecovery = new CountDownLatch(1);
          doAnswer(invocation -> {
              int attempt = dlqAttempts.incrementAndGet();
              if (attempt == 1) {
                  firstFailure.countDown();
                  return CompletableFuture.failedFuture(
                          new IllegalStateException("controlled DLQ publish failure"));
              }
              recoveryAttempt.countDown();
              if (!allowRecovery.await(10, TimeUnit.SECONDS)) {
                  return CompletableFuture.failedFuture(new IllegalStateException("recovery gate timed out"));
              }
              return invocation.callRealMethod();
          }).when(faultInjectedTemplate).send(eq("raw-news-dlq"), eq("AAPL"), any());
          KafkaProducerService producer = new KafkaProducerService(faultInjectedTemplate, objectMapper);

          KafkaReceiver<String, String> receiver = receiver(sourceTopic, groupId);
          SentimentProcessorService processor = new SentimentProcessorService(receiver, producer, objectMapper);
          Consumer<String, String> dlqConsumer = newConsumer("dlq-reader-" + UUID.randomUUID());
          dlqConsumer.subscribe(List.of(dlqTopic));
          // Complete partition assignment before the controlled source record is sent.
          dlqConsumer.poll(Duration.ofMillis(200));
          processor.bootstrap();
          String malformedSource = "{malformed controlled source fixture";

          try {
              kafkaTemplate.send(sourceTopic, "AAPL", malformedSource).get(10, TimeUnit.SECONDS);
              assertThat(firstFailure.await(10, TimeUnit.SECONDS)).isTrue();

              // The consumer observed and failed to dead-letter the source record;
              // no source offset may have been committed at this point.
              assertNoCommittedOffset(groupId, sourceTopic, Duration.ofSeconds(5));
              assertThat(pollForRecord(dlqConsumer, Duration.ofMillis(250))).isNull();

              // The receive stream must redeliver the original after its retry delay.
              assertThat(recoveryAttempt.await(12, TimeUnit.SECONDS)).isTrue();
              assertThat(dlqAttempts).hasValue(2);
              assertThat(pollForRecord(dlqConsumer, Duration.ofMillis(250))).isNull();

              allowRecovery.countDown();
              ConsumerRecord<String, String> deadLetter = pollForRecord(dlqConsumer, Duration.ofSeconds(10));
              assertThat(deadLetter).isNotNull();
              assertThat(deadLetter.key()).isEqualTo("AAPL");
              assertThat(deadLetter.value()).isEqualTo(malformedSource);
              awaitCommittedOffset(groupId, sourceTopic, 1L, Duration.ofSeconds(15));
              assertThat(dlqAttempts).hasValue(2);
          } finally {
              allowRecovery.countDown();
              processor.stop();
              dlqConsumer.close();
          }
      }

      private static KafkaReceiver<String, String> receiver(String topic, String groupId) {
          Map<String, Object> properties = new HashMap<>();
          properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString());
          properties.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
          properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
          properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
          properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
          properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
          return KafkaReceiver.create(ReceiverOptions.<String, String>create(properties)
                  .subscription(Set.of(topic))
                  .commitInterval(Duration.ofMillis(100))
                  .commitBatchSize(1));
      }

      private static Consumer<String, String> newConsumer(String groupId) {
          Map<String, Object> properties = new HashMap<>();
          properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString());
          properties.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
          properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
          properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
          properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
          properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
          return new KafkaConsumer<>(properties);
      }

      private static ConsumerRecord<String, String> pollForRecord(
              Consumer<String, String> consumer, Duration timeout) {
          long deadline = System.nanoTime() + timeout.toNanos();
          while (System.nanoTime() < deadline) {
              ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(100));
              for (ConsumerRecord<String, String> record : records) return record;
          }
          return null;
      }

      private static void awaitCommittedOffset(
              String groupId, String topic, long expectedOffset, Duration timeout) throws Exception {
          long deadline = System.nanoTime() + timeout.toNanos();
          try (AdminClient admin = AdminClient.create(Map.of(
                  AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString()))) {
              TopicPartition partition = new TopicPartition(topic, 0);
              while (System.nanoTime() < deadline) {
                  var offsets = admin.listConsumerGroupOffsets(groupId)
                          .partitionsToOffsetAndMetadata().get(2, TimeUnit.SECONDS);
                  var committed = offsets.get(partition);
                  if (committed != null && committed.offset() >= expectedOffset) return;
                  Thread.sleep(50);
              }
          }
          throw new AssertionError("Consumer group did not commit offset " + expectedOffset + " for " + topic);
      }

      private static void assertNoCommittedOffset(String groupId, String topic, Duration timeout) throws Exception {
          long deadline = System.nanoTime() + timeout.toNanos();
          TopicPartition partition = new TopicPartition(topic, 0);
          try (AdminClient admin = AdminClient.create(Map.of(
                  AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString()))) {
              while (System.nanoTime() < deadline) {
                  var offsets = admin.listConsumerGroupOffsets(groupId)
                          .partitionsToOffsetAndMetadata().get(2, TimeUnit.SECONDS);
                  var committed = offsets.get(partition);
                  if (committed == null || committed.offset() == 0L) return;
                  Thread.sleep(50);
              }
          }
          throw new AssertionError("Source offset advanced before DLQ recovery for " + topic);
      }

      private static reactor.core.publisher.Flux<Void> scrapeOneFeed(RssScraper scraper, String feedUrl) {
          return (reactor.core.publisher.Flux<Void>) ReflectionTestUtils.invokeMethod(
                  scraper, "scrapeFeed", feedUrl, "AAPL");
      }

      private static String topic(String purpose) {
          return "isolated-" + purpose + "-" + UUID.randomUUID().toString().replace("-", "");
      }

      private static void addTopics(String... topics) {
          Set<String> existing = broker.getTopics();
          String[] missing = java.util.Arrays.stream(topics)
                  .filter(topic -> !existing.contains(topic))
                  .toArray(String[]::new);
          if (missing.length > 0) broker.addTopics(missing);
      }

      private static String rssFixture() {
          return """
                  <?xml version="1.0" encoding="UTF-8"?>
                  <rss version="2.0"><channel>
                    <title>Controlled Sentio RSS Fixture</title>
                    <link>http://fixture.invalid/</link>
                    <description>Deterministic local fixture</description>
                    <item>
                      <title>Controlled RSS fixture: Apple reports strong growth</title>
                      <link>http://fixture.invalid/articles/aapl-001</link>
                      <guid>fixture-aapl-001</guid>
                      <pubDate>Mon, 02 Nov 2026 10:00:00 GMT</pubDate>
                      <description>Fixture only; no external data.</description>
                    </item>
                  </channel></rss>
                  """;
      }
  }
