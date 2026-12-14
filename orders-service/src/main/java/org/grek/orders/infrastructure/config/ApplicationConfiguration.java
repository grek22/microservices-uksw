package org.grek.orders.infrastructure.config;

import org.grek.orders.application.OrderService;
import org.grek.orders.application.port.out.OrderRepository;
import org.grek.orders.application.port.out.OrderEventPublisher;
import org.grek.orders.application.port.out.StockLookup;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ApplicationConfiguration {
    @Bean
    org.grek.orders.application.port.in.OrderService orderService(OrderRepository store, OrderEventPublisher events,
                                                                 StockLookup stock) {
        return new OrderService(store, events, stock);
    }
}
