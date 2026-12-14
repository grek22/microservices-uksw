package org.grek.orders.application;

import java.util.NoSuchElementException;
import java.util.UUID;

import org.grek.orders.application.port.out.OrderEventPublisher;
import org.grek.orders.application.port.out.OrderRepository;
import org.grek.orders.application.port.out.StockLookup;
import org.grek.orders.domain.CustomerOrder;

public class OrderService implements org.grek.orders.application.port.in.OrderService {
    private final OrderRepository orders;
    private final OrderEventPublisher events;
    private final StockLookup stock;

    public OrderService(OrderRepository orders, OrderEventPublisher events, StockLookup stock) {
        this.orders = orders;
        this.events = events;
        this.stock = stock;
    }

    @Override
    public CustomerOrder place(String productId, int quantity) {
        CustomerOrder order = new CustomerOrder(productId, quantity);
        orders.save(order);
        try {
            events.orderPlaced(order);
        } catch (RuntimeException failure) {
            throw new OrderPublicationException(order.getId(), failure);
        }
        return order;
    }

    @Override
    public CustomerOrder find(UUID id) {
        return orders.find(id).orElseThrow(() -> new NoSuchElementException("Order not found: " + id));
    }

    @Override
    public ProductStock currentStock(UUID id) {
        return stock.find(find(id).getProductId());
    }

    @Override
    public CustomerOrder cancel(UUID id) {
        CustomerOrder order = find(id);
        order.cancel();
        orders.save(order);
        try {
            events.orderCancelled(order);
        } catch (RuntimeException failure) {
            throw new OrderPublicationException(id, failure);
        }
        return order;
    }

    @Override
    public void applyStockResult(UUID orderId, String productId, int quantity, boolean reserved) {
        CustomerOrder order = find(orderId);
        order.applyReservation(productId, quantity, reserved);
        orders.save(order);
    }
}
