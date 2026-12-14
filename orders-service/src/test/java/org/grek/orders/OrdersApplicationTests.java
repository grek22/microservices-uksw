package org.grek.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.grek.orders.infrastructure.messaging.StockReservedEvent;
import org.grek.orders.infrastructure.messaging.StockRejectedEvent;
import org.grek.orders.infrastructure.messaging.EventType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(classes = OrdersApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:orders-test", "spring.jpa.hibernate.ddl-auto=create-drop"})
@ActiveProfiles("test")
@EmbeddedKafka(partitions = 3, topics = {"orders.events.v1", "inventory.events.v1",
        "inventory.events.v1.DLT", "orders.cancelled.v1", "infrastructure.probe.v1"})
@DirtiesContext
class OrdersApplicationTests {
    @Value("${local.server.port}")
    int port;
    @Autowired
    JsonMapper json;
    @Autowired
    KafkaTemplate<String, String> kafka;
    @Autowired
    EmbeddedKafkaBroker broker;

    @Test
    void exposesSwaggerUiAndTheOrderContractWithUsableExamples() throws Exception {
        var response = get("/v3/api-docs");
        assertThat(response.statusCode()).isEqualTo(200);
        var document = json.readTree(response.body());
        assertThat(document.get("info").get("title").asString()).isEqualTo("API zamówień");
        assertThat(document.get("paths").has("/orders")).isTrue();
        assertThat(document.get("paths").has("/orders/{id}/cancel")).isTrue();
        assertThat(document.get("paths").has("/orders/{id}/stock")).isTrue();
        assertThat(document.get("paths").has("/actuator/shutdown")).isFalse();
        var properties = document.get("components").get("schemas").get("CreateOrderRequest").get("properties");
        assertThat(properties.get("productId").get("example").asString()).isEqualTo("BOOK-1");
        assertThat(properties.get("quantity").get("example").asInt()).isEqualTo(2);
        var ui = get("/swagger-ui/index.html");
        assertThat(ui.statusCode()).isEqualTo(200);
        assertThat(ui.body()).contains("swagger-ui-bundle.js");
    }

    @Test
    void createsAndReadsAnOrderWithoutTheInventoryService() throws Exception {
        var response = post("{\"productId\":\"BOOK-1\",\"quantity\":2}");
        assertThat(response.statusCode()).isEqualTo(201);
        var order = json.readTree(response.body());
        assertThat(order.get("status").asString()).isEqualTo("PENDING");
        assertThat(response.headers().firstValue("Location")).hasValue("/orders/" + order.get("id").asString());
        var stored = get("/orders/" + order.get("id").asString());
        assertThat(stored.statusCode()).isEqualTo(200);
        assertThat(json.readTree(stored.body()).get("quantity").asInt()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"productId\":\"BOOK-1\",\"quantity\":0}",
            "{\"productId\":\"BOOK-1\",\"quantity\":-1}",
            "{\"productId\":\"\",\"quantity\":2}"
    })
    void rejectsInvalidOrders(String body) throws Exception {
        assertThat(post(body).statusCode()).isEqualTo(400);
    }

    @Test
    void returns404ForAnUnknownOrder() throws Exception {
        assertThat(get("/orders/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
        assertThat(get("/orders/" + UUID.randomUUID() + "/stock").statusCode()).isEqualTo(404);
    }

    @Test
    void onlyStockLookupNeedsAnInventoryInstance() throws Exception {
        var created = json.readTree(post("{\"productId\":\"BOOK-1\",\"quantity\":2}").body());
        String path = "/orders/" + created.get("id").asString();
        assertThat(get(path + "/stock").statusCode()).isEqualTo(503);
        assertThat(json.readTree(get(path).body()).get("status").asString()).isEqualTo("PENDING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"StockReserved", "StockRejected"})
    void reactsToAStockResultReceivedThroughKafka(String type) throws Exception {
        var created = json.readTree(post("{\"productId\":\"BOOK-1\",\"quantity\":2}").body());
        UUID orderId = UUID.fromString(created.get("id").asString());
        Object result = type.equals("StockReserved")
                ? new StockReservedEvent(UUID.randomUUID(), EventType.STOCK_RESERVED, 1, Instant.now(), orderId, "BOOK-1", 2)
                : new StockRejectedEvent(UUID.randomUUID(), EventType.STOCK_REJECTED, 1, Instant.now(), orderId, "BOOK-1", 2, "INSUFFICIENT_STOCK");
        kafka.send("inventory.events.v1", orderId.toString(), json.writeValueAsString(result)).get(10, TimeUnit.SECONDS);
        String expected = type.equals("StockReserved") ? "CONFIRMED" : "REJECTED";
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(json.readTree(get("/orders/" + orderId).body()).get("status").asString()).isEqualTo(expected));
    }

    @Test
    void cancellationPublishesAReadyToUseEventForTheStudentExercise() throws Exception {
        var created = json.readTree(post("{\"productId\":\"BOOK-1\",\"quantity\":2}").body());
        UUID orderId = UUID.fromString(created.get("id").asString());
        var result = new StockReservedEvent(UUID.randomUUID(), EventType.STOCK_RESERVED, 1, Instant.now(), orderId, "BOOK-1", 2);
        kafka.send("inventory.events.v1", orderId.toString(), json.writeValueAsString(result)).get(10, TimeUnit.SECONDS);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(json.readTree(get("/orders/" + orderId).body()).get("status").asString()).isEqualTo("CONFIRMED"));

        try (var consumer = new KafkaConsumer<String, String>(consumerConfiguration())) {
            consumer.subscribe(List.of("orders.cancelled.v1"));
            try (var client = HttpClient.newHttpClient()) {
                var cancelled = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/orders/" + orderId + "/cancel"))
                        .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
                assertThat(cancelled.statusCode()).isEqualTo(200);
                assertThat(json.readTree(cancelled.body()).get("status").asString()).isEqualTo("CANCELLED");
            }
            var record = KafkaTestUtils.getSingleRecord(consumer, "orders.cancelled.v1", Duration.ofSeconds(15));
            assertThat(record.key()).isEqualTo(orderId.toString());
            var event = json.readTree(record.value());
            assertThat(event.get("eventType").asString()).isEqualTo("OrderCancelled");
            assertThat(event.get("quantity").asInt()).isEqualTo(2);
        }
    }

    @Test
    void cannotCancelAPendingOrder() throws Exception {
        var created = json.readTree(post("{\"productId\":\"BOOK-1\",\"quantity\":2}").body());
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/orders/"
                            + created.get("id").asString() + "/cancel"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(409);
        }
    }

    @Test
    void configuredProducerAndIndependentConsumerExchangeARecordOverKafka() throws Exception {
        try (var consumer = new KafkaConsumer<String, String>(consumerConfiguration())) {
            consumer.subscribe(List.of("infrastructure.probe.v1"));
            kafka.send("infrastructure.probe.v1", "probe-key", "{\"probe\":true}").get(10, TimeUnit.SECONDS);
            var record = KafkaTestUtils.getSingleRecord(consumer, "infrastructure.probe.v1", Duration.ofSeconds(20));
            assertThat(record.key()).isEqualTo("probe-key");
            assertThat(record.value()).isEqualTo("{\"probe\":true}");
        }
    }

    private HashMap<String, Object> consumerConfiguration() {
        var configuration = new HashMap<String, Object>();
        configuration.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString());
        configuration.put(ConsumerConfig.GROUP_ID_CONFIG, "probe-" + UUID.randomUUID());
        configuration.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        configuration.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        configuration.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        configuration.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        return configuration;
    }

    private HttpResponse<String> post(String body) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/orders"))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))
                    .build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpResponse<String> get(String path) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }
}
