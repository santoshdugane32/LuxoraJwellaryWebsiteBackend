package com.example.demo.controller;

import com.example.demo.model.GoldRate;
import com.example.demo.model.Order;
import com.example.demo.model.OrderItem;
import com.example.demo.model.OrderStatus;
import com.example.demo.model.Product;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.ProductRepository;
import com.example.demo.service.GoldRateService;
import com.example.demo.service.OrderService;
import com.example.demo.service.PriceService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderControllerTest {

    private Authentication auth(String email) {
        return new UsernamePasswordAuthenticationToken(email, null, List.of());
    }

    @Test
    void placeOrderRejectsDuplicateLineItemsExceedingStock() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        OrderService orderService = mock(OrderService.class);
        GoldRateService goldRateService = mock(GoldRateService.class);
        PriceService priceService = new PriceService();

        OrderController controller = new OrderController(
                orderRepo, productRepo, orderService, goldRateService, priceService, mock(com.example.demo.service.InventoryService.class));

        GoldRate rate = new GoldRate();
        rate.setGold24k(10000);
        rate.setGold22k(9167);
        when(goldRateService.getPricingRate()).thenReturn(rate);

        Product ring = new Product(10L, "Gold Ring", "Gold", null, 1, 22, 5.0, 10.0);
        when(productRepo.findByIdForUpdate(10L)).thenReturn(Optional.of(ring));

        OrderItem item1 = new OrderItem();
        item1.setProductId(10L);
        item1.setQuantity(1);
        OrderItem item2 = new OrderItem();
        item2.setProductId(10L);
        item2.setQuantity(1);

        Order request = new Order();
        request.setItems(List.of(item1, item2));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.placeOrder(request, auth("buyer@example.com")));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void placeOrderDropsClientSuppliedTimestampsAndComputesServerTotal() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        OrderService orderService = mock(OrderService.class);
        GoldRateService goldRateService = mock(GoldRateService.class);
        PriceService priceService = new PriceService();

        OrderController controller = new OrderController(
                orderRepo, productRepo, orderService, goldRateService, priceService, mock(com.example.demo.service.InventoryService.class));

        GoldRate rate = new GoldRate();
        rate.setGold24k(10000);
        rate.setGold22k(9000);
        when(goldRateService.getPricingRate()).thenReturn(rate);

        Product necklace = new Product(7L, "22K Necklace", "Gold", null, 5, 22, 10.0, 10.0);
        when(productRepo.findByIdForUpdate(7L)).thenReturn(Optional.of(necklace));
        when(orderRepo.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        LocalDateTime forged = LocalDateTime.of(2020, 1, 1, 0, 0);
        OrderItem item = new OrderItem();
        item.setProductId(7L);
        item.setQuantity(2);
        item.setPrice(1.0); // spoofed

        Order request = new Order();
        request.setId(999L);
        request.setUserEmail("spoof@example.com");
        request.setTotalAmount(1.0);
        request.setStatus(OrderStatus.DELIVERED);
        request.setConfirmedAt(forged);
        request.setShippedAt(forged);
        request.setDeliveredAt(forged);
        request.setCancelledAt(forged);
        request.setRefundedAt(forged);
        request.setItems(List.of(item));

        Order saved = controller.placeOrder(request, auth("real@example.com"));

        assertNull(saved.getId());
        assertEquals("real@example.com", saved.getUserEmail());
        assertEquals(OrderStatus.PENDING, saved.getStatus());
        assertNotNull(saved.getOrderDate());
        assertNull(saved.getConfirmedAt());
        assertNull(saved.getShippedAt());
        assertNull(saved.getDeliveredAt());
        assertNull(saved.getCancelledAt());
        assertNull(saved.getRefundedAt());
        // 22K: 10g * 9000 = 90000; +10% making = 99000; +3% GST = 101970; x2 = 203940
        assertEquals(203940.0, saved.getTotalAmount());
        assertEquals(1, saved.getItems().size());
        assertEquals(101970.0, saved.getItems().get(0).getPrice());
    }

    @Test
    void placeOrderNormalizesEmailAndMapsArithmeticExceptionToSafeMessage() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        OrderService orderService = mock(OrderService.class);
        GoldRateService goldRateService = mock(GoldRateService.class);
        PriceService priceService = mock(PriceService.class);

        OrderController controller = new OrderController(
                orderRepo, productRepo, orderService, goldRateService, priceService, mock(com.example.demo.service.InventoryService.class));

        GoldRate rate = new GoldRate();
        rate.setGold24k(10000);
        when(goldRateService.getPricingRate()).thenReturn(rate);

        Product ring = new Product(10L, "Gold Ring", "Gold", null, 5, 22, 5.0, 10.0);
        when(productRepo.findByIdForUpdate(10L)).thenReturn(Optional.of(ring));
        when(priceService.calculatePrice(ring, rate))
                .thenThrow(new ArithmeticException("overflow details"));

        OrderItem item = new OrderItem();
        item.setProductId(10L);
        item.setQuantity(1);
        Order request = new Order();
        request.setItems(List.of(item));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.placeOrder(request, auth("  Buyer@Example.COM  ")));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertEquals("Invalid product pricing parameters", ex.getReason());
    }

    @Test
    void orderQueriesNormalizeUserEmail() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        OrderService orderService = mock(OrderService.class);
        GoldRateService goldRateService = mock(GoldRateService.class);
        PriceService priceService = new PriceService();

        OrderController controller = new OrderController(
                orderRepo, productRepo, orderService, goldRateService, priceService, mock(com.example.demo.service.InventoryService.class));

        controller.getMyOrders(auth("  Buyer@Example.COM "));
        verify(orderService).getOrdersByEmail("buyer@example.com");

        controller.getUserOrders(auth("  Buyer@Example.COM "), 0, 5, null, null);
        verify(orderRepo).findByUserEmail(org.mockito.ArgumentMatchers.eq("buyer@example.com"), any());
    }
}
