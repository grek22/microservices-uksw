package org.grek.orders.infrastructure.adapter.out.http;

import java.util.NoSuchElementException;
import org.grek.orders.application.InventoryUnavailableException;
import org.grek.orders.application.ProductStock;
import org.grek.orders.application.port.out.StockLookup;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class InventoryHttpAdapter implements StockLookup {
    private final RestClient client;

    InventoryHttpAdapter(@LoadBalanced RestClient.Builder builder) {
        client = builder.baseUrl("http://inventory-service").build();
    }

    @Override
    public ProductStock find(String productId) {
        try {
            return client.get().uri("/inventory/{productId}", productId)
                    .retrieve().requiredBody(ProductStock.class);
        } catch (HttpClientErrorException.NotFound failure) {
            throw new NoSuchElementException("Product not found: " + productId, failure);
        } catch (RestClientException | IllegalStateException failure) {
            throw new InventoryUnavailableException(failure);
        }
    }
}
