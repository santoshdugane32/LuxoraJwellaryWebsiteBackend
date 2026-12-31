package com.example.demo.service;

import com.example.demo.model.Order;
import com.example.demo.model.OrderItem;
import com.example.demo.model.OrderStatus;
import com.example.demo.model.ProductReview;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.ProductReviewRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.time.Instant;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class ProductReviewPersistenceTest {
    @Autowired OrderRepository orders;
    @Autowired ProductReviewRepository reviews;

    @Test void deliveredOrderQualifiesAndRatingIsStored() {
        Order order = new Order();
        order.setUserEmail("buyer@example.com");
        order.setStatus(OrderStatus.DELIVERED);
        OrderItem item = new OrderItem();
        item.setProductId(42L);
        item.setOrder(order);
        order.setItems(new ArrayList<>(java.util.List.of(item)));
        orders.saveAndFlush(order);
        assertEquals(1, orders.countPurchasedProduct("buyer@example.com", 42L, OrderStatus.DELIVERED));
        assertEquals(0, orders.countPurchasedProduct("other@example.com", 42L, OrderStatus.DELIVERED));
        ProductReview review = new ProductReview();
        review.setProductId(42L);
        review.setReviewerEmail("buyer@example.com");
        review.setRating(4);
        review.setComment("Lovely ring");
        review.setCreatedAt(Instant.now());
        review.setUpdatedAt(Instant.now());
        reviews.saveAndFlush(review);
        assertEquals(4.0, reviews.averageRating(42L));
    }
}
