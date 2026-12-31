package com.example.demo.service;

import com.example.demo.model.Order;
import com.example.demo.model.OrderItem;
import com.example.demo.model.Product;
import com.example.demo.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InventoryServiceTest {
    private Order order(int quantity) {
        OrderItem item = new OrderItem();
        item.setProductId(1L);
        item.setQuantity(quantity);
        Order order = new Order();
        order.setItems(List.of(item));
        return order;
    }

    @Test
    void deductsOnceAndRestoresOnce() {
        ProductRepository products = mock(ProductRepository.class);
        Product product = new Product();
        product.setStock(5);
        when(products.findByIdForUpdate(1L)).thenReturn(Optional.of(product));
        InventoryService inventory = new InventoryService(products);
        Order order = order(2);
        inventory.deduct(order);
        inventory.deduct(order);
        assertEquals(3, product.getStock());
        inventory.restore(order);
        inventory.restore(order);
        assertEquals(5, product.getStock());
    }

    @Test
    void rejectsInsufficientStock() {
        ProductRepository products = mock(ProductRepository.class);
        Product product = new Product();
        product.setStock(1);
        when(products.findByIdForUpdate(1L)).thenReturn(Optional.of(product));
        Order order = order(2);
        assertThrows(ResponseStatusException.class, () -> new InventoryService(products).deduct(order));
        assertEquals(1, product.getStock());
        assertFalse(order.getInventoryDeducted());
    }
}
