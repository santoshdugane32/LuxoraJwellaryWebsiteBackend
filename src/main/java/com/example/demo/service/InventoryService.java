package com.example.demo.service;

import com.example.demo.model.Order;
import com.example.demo.model.OrderItem;
import com.example.demo.model.Product;
import com.example.demo.repository.ProductRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.TreeMap;

@Service
public class InventoryService {
    private final ProductRepository products;

    public InventoryService(ProductRepository products) {
        this.products = products;
    }

    // Called inside the order/payment transaction. Lock products in ID order.
    public void deduct(Order order) {
        if (Boolean.TRUE.equals(order.getInventoryDeducted())) return;
        Map<Long, Integer> quantities = quantities(order);
        for (var entry : quantities.entrySet()) {
            Product product = products.findByIdForUpdate(entry.getKey())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Product no longer exists"));
            if (product.getStock() == null || product.getStock() < entry.getValue()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Insufficient stock for " + product.getName());
            }
            product.setStock(product.getStock() - entry.getValue());
        }
        order.setInventoryDeducted(true);
    }

    public void restore(Order order) {
        if (!Boolean.TRUE.equals(order.getInventoryDeducted())) return;
        for (var entry : quantities(order).entrySet()) {
            Product product = products.findByIdForUpdate(entry.getKey())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Product no longer exists"));
            if (product.getStock() == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Product stock is unavailable");
            }
            product.setStock(Math.addExact(product.getStock(), entry.getValue()));
        }
        order.setInventoryDeducted(false);
    }

    private Map<Long, Integer> quantities(Order order) {
        Map<Long, Integer> result = new TreeMap<>();
        if (order.getItems() == null || order.getItems().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order has no items");
        }
        for (OrderItem item : order.getItems()) {
            if (item == null || item.getProductId() == null || item.getQuantity() == null || item.getQuantity() <= 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid order item");
            }
            result.merge(item.getProductId(), item.getQuantity(), Math::addExact);
        }
        return result;
    }
}
