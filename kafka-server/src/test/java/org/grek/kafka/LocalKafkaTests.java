package org.grek.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalKafkaTests {
    @Test
    void publishesConnectionDetailsForAnIndependentBroker(@TempDir Path temp) throws Exception {
        Path file = temp.resolve("kafka.properties");
        try (var kafka = new LocalKafka(file)) {
            kafka.start();
            var properties = new Properties();
            try (var reader = Files.newBufferedReader(file)) {
                properties.load(reader);
            }
            String address = properties.getProperty("spring.kafka.bootstrap-servers");
            try (var admin = Admin.create(Map.of("bootstrap.servers", address))) {
                assertThat(admin.listTopics().names().get(10, TimeUnit.SECONDS))
                        .contains("orders.events.v1", "inventory.events.v1", "orders.cancelled.v1");
            }
        }
        assertThat(file).doesNotExist();
    }
}
