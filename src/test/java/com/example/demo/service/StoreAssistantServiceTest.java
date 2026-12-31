package com.example.demo.service;

import com.example.demo.model.Order;
import com.example.demo.model.OrderStatus;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StoreAssistantServiceTest {
    private final ProductRepository products = mock(ProductRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final StoreAssistantService service = new StoreAssistantService(products, orders,
            mock(GoldRateService.class), mock(PriceService.class));

    @Test void guestsAreAskedToSignInForOrders() {
        var reply = service.answer("Track my order #123", null);
        assertFalse(reply.aiGenerated());
        assertTrue(reply.orders().isEmpty());
        verifyNoInteractions(orders);
    }

    @Test void orderLookupUsesTheCurrentCustomer() {
        Order order = new Order(); order.setId(123L); order.setStatus(OrderStatus.SHIPPED);
        when(orders.findByIdAndUserEmail(123L, "buyer@example.com")).thenReturn(Optional.of(order));
        var reply = service.answer("Where is order #123?", "buyer@example.com");
        assertEquals("SHIPPED", reply.orders().getFirst().status());
        assertFalse(reply.aiGenerated());
        verify(orders).findByIdAndUserEmail(123L, "buyer@example.com");
    }

    @Test void rejectsEmptyOrOversizedQuestions() {
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> service.answer(" ", null)).getStatusCode());
        assertThrows(ResponseStatusException.class, () -> service.answer("x".repeat(501), null));
    }

}
