package com.example.demo.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.time.Instant;

@Entity
@Table(name = "product_reviews", uniqueConstraints = @UniqueConstraint(columnNames = {"product_id", "reviewer_email"}),
        indexes = @Index(name = "idx_review_product_created", columnList = "product_id,created_at"))
@Getter
@Setter
public class ProductReview {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "product_id", nullable = false)
    private Long productId;
    @Column(name = "reviewer_email", nullable = false)
    private String reviewerEmail;
    @Column(nullable = false)
    private int rating;
    @Column(nullable = false, length = 2000)
    private String comment;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
