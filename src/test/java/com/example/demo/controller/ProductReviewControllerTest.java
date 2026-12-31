package com.example.demo.controller;

import com.example.demo.model.OrderStatus;
import com.example.demo.model.ProductReview;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.ProductRepository;
import com.example.demo.repository.ProductReviewRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductReviewControllerTest {
    private final ProductReviewRepository reviews = mock(ProductReviewRepository.class);
    private final ProductRepository products = mock(ProductRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final ProductReviewController controller = new ProductReviewController(reviews, products, orders);
    private final UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken("buyer@example.com", null, java.util.List.of());

    @Test void onlyDeliveredPurchasesCanReview() {
        when(products.existsById(1L)).thenReturn(true);
        var ex = assertThrows(ResponseStatusException.class, () -> controller.save(1L, new ProductReviewController.ReviewInput(5, "Lovely"), auth));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(reviews, never()).saveAndFlush(any());
    }

    @Test void validatesRatingAndComment() {
        when(products.existsById(1L)).thenReturn(true);
        var ex = assertThrows(ResponseStatusException.class, () -> controller.save(1L, new ProductReviewController.ReviewInput(6, " "), auth));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test void updatesExistingReview() {
        when(products.existsById(1L)).thenReturn(true);
        when(orders.countPurchasedProduct("buyer@example.com", 1L, OrderStatus.DELIVERED)).thenReturn(1L);
        ProductReview existing = new ProductReview();
        existing.setId(9L);
        when(reviews.findByProductIdAndReviewerEmail(1L, "buyer@example.com")).thenReturn(Optional.of(existing));
        when(reviews.saveAndFlush(existing)).thenReturn(existing);
        var result = controller.save(1L, new ProductReviewController.ReviewInput(4, " Nice "), auth);
        assertEquals(9L, result.id());
        assertEquals(4, result.rating());
        assertEquals("Nice", result.comment());
    }
}
