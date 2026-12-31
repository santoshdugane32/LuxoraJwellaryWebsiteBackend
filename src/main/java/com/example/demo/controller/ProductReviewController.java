package com.example.demo.controller;

import com.example.demo.model.OrderStatus;
import com.example.demo.model.ProductReview;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.ProductRepository;
import com.example.demo.repository.ProductReviewRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.Locale;

@RestController
public class ProductReviewController {
    private final ProductReviewRepository reviews;
    private final ProductRepository products;
    private final OrderRepository orders;

    public ProductReviewController(ProductReviewRepository reviews, ProductRepository products, OrderRepository orders) {
        this.reviews = reviews;
        this.products = products;
        this.orders = orders;
    }

    public record ReviewInput(int rating, String comment) {}
    public record ReviewView(Long id, int rating, String comment, Instant createdAt, Instant updatedAt) {}
    public record ReviewPage(Double averageRating, long total, int totalPages, int page, Page<ReviewView> reviews) {}

    private ReviewView view(ProductReview review) {
        return new ReviewView(review.getId(), review.getRating(), review.getComment(), review.getCreatedAt(), review.getUpdatedAt());
    }

    private void requireProduct(Long id) {
        if (id == null || id <= 0 || !products.existsById(id))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
    }

    private String email(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || auth.getName() == null)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in to review");
        return auth.getName().trim().toLowerCase(Locale.ROOT);
    }

    @GetMapping("/api/products/{id}/reviews")
    @Transactional(readOnly = true)
    public ReviewPage list(@PathVariable Long id, @RequestParam(defaultValue = "0") int page) {
        requireProduct(id);
        if (page < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page");
        Page<ProductReview> result = reviews.findByProductId(id, PageRequest.of(page, 10,
                Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        Double average = reviews.averageRating(id);
        return new ReviewPage(average == null ? 0 : average, result.getTotalElements(), result.getTotalPages(), page, result.map(this::view));
    }

    @PostMapping("/api/reviews/products/{id}")
    @Transactional
    public ReviewView save(@PathVariable Long id, @RequestBody ReviewInput input, Authentication auth) {
        String email = email(auth);
        requireProduct(id);
        if (input == null || input.rating() < 1 || input.rating() > 5 || input.comment() == null
                || input.comment().isBlank() || input.comment().trim().length() > 2000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a rating from 1 to 5 and a comment up to 2000 characters");
        if (orders.countPurchasedProduct(email, id, OrderStatus.DELIVERED) == 0)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only customers with a delivered purchase can review");
        ProductReview review = reviews.findByProductIdAndReviewerEmail(id, email).orElseGet(ProductReview::new);
        Instant now = Instant.now();
        if (review.getId() == null) {
            review.setProductId(id);
            review.setReviewerEmail(email);
            review.setCreatedAt(now);
        }
        review.setRating(input.rating());
        review.setComment(input.comment().trim());
        review.setUpdatedAt(now);
        try { return view(reviews.saveAndFlush(review)); }
        catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Review changed concurrently. Please retry.", ex);
        }
    }

    @GetMapping("/api/reviews/products/{id}/mine")
    @Transactional(readOnly = true)
    public ReviewView mine(@PathVariable Long id, Authentication auth) {
        return reviews.findByProductIdAndReviewerEmail(id, email(auth)).map(this::view).orElse(null);
    }
}
