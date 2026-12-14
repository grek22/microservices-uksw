package org.grek.orders.application.port.out;

import org.grek.orders.application.ProductStock;

public interface StockLookup {
    ProductStock find(String productId);
}
