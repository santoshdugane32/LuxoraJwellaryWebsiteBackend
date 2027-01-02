package com.example.demo.service;

import com.example.demo.controller.AdminOrderController;
import com.example.demo.controller.OrderController;
import com.example.demo.model.GoldRate;
import com.example.demo.model.Order;
import com.example.demo.model.OrderItem;
import com.example.demo.model.OrderStatus;
import com.example.demo.model.Product;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.PaymentRepository;
import com.example.demo.repository.ProductRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@Import({InventoryService.class, PriceService.class})
class InventoryPersistenceTest {
    @Autowired ProductRepository products;
    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired InventoryService inventory;
    @Autowired PriceService prices;
    @Autowired EntityManager em;

    @Test
    void purchaseReservesStockOnceAndCancellationRestoresIt() {
        Product product = new Product(null, "Ring", "Gold", null, 3, 22, 2.0, 10.0);
        products.saveAndFlush(product);
        Long productId = product.getId();
        GoldRate rate = new GoldRate();
        rate.setGold24k(10000);
        rate.setGold22k(9167);
        GoldRateService rates = mock(GoldRateService.class);
        when(rates.getPricingRate()).thenReturn(rate);
        OrderController checkout = new OrderController(orders, products, new OrderService(orders), rates, prices, inventory);
        OrderItem item = new OrderItem();
        item.setProductId(productId);
        item.setQuantity(2);
        Order request = new Order();
        request.setRecipientName("Aarav Sharma");
        request.setContactNumber("9876543210");
        request.setAddressLine1("Flat 4B, Heritage Residency");
        request.setCity("Pune");
        request.setState("Maharashtra");
        request.setPostalCode("411001");
        request.setItems(List.of(item));
        Order saved = checkout.placeOrder(request,
                new UsernamePasswordAuthenticationToken("buyer@example.com", null, List.of()));
        Long orderId = saved.getId();
        em.flush();
        em.clear();
        assertEquals(1, products.findById(productId).orElseThrow().getStock());
        Order reloaded = orders.findById(orderId).orElseThrow();
        inventory.deduct(reloaded);
        assertThrows(ResponseStatusException.class, () -> checkout.placeOrder(request,
                new UsernamePasswordAuthenticationToken("buyer@example.com", null, List.of())));
        new AdminOrderController(orders, payments, inventory).updateOrderStatus(orderId, OrderStatus.CANCELLED);
        em.flush();
        em.clear();
        assertEquals(3, products.findById(productId).orElseThrow().getStock());
        assertEquals(OrderStatus.CANCELLED, orders.findById(orderId).orElseThrow().getStatus());
    }
}
