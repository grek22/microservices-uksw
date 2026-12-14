package org.grek.kafka;

import java.io.IOException;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class KafkaServerApplication {
    public static void main(String[] args) {
        SpringApplication.run(KafkaServerApplication.class, args);
    }

    @Bean
    LocalKafka localKafka(@Value("${lab.connection-file:.local/kafka.properties}") Path connectionFile)
            throws IOException {
        var kafka = new LocalKafka(connectionFile);
        try {
            kafka.start();
            return kafka;
        } catch (IOException | RuntimeException | Error failure) {
            kafka.close();
            throw failure;
        }
    }
}
