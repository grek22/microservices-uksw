package org.grek.orders.application.port.in;

import java.util.UUID;
import org.grek.orders.application.ProductStock;
import org.grek.orders.domain.CustomerOrder;

public interface OrderService {
    CustomerOrder place(String productId, int quantity);
    CustomerOrder find(UUID id);
    ProductStock currentStock(UUID id);
    CustomerOrder cancel(UUID id);
    void applyStockResult(UUID orderId, String productId, int quantity, boolean reserved);
}
