package com.example.demo.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Stores actual jewellery image file bytes in PostgreSQL BYTEA alongside
 * validated metadata and deterministic per-product gallery ordering.
 *
 * NOTE: Never use @Lob on byte[] with PostgreSQL (Hibernate would store OID
 * large-object references instead of BYTEA). Always query metadata projections
 * for catalog/gallery listings so image_data is never read unnecessarily.
 */
@Entity
@Table(
        name = "product_images",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "ux_product_images_product_checksum",
                        columnNames = {"product_id", "checksum"}
                )
        },
        indexes = {
                @Index(
                        name = "idx_product_images_product_order",
                        columnList = "product_id, display_order, id"
                )
        }
)
@Getter
@Setter
@NoArgsConstructor
public class ProductImage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @JdbcTypeCode(SqlTypes.VARBINARY)
    @Column(name = "image_data", nullable = false, columnDefinition = "BYTEA")
    private byte[] imageData;

    @JdbcTypeCode(SqlTypes.VARBINARY)
    @Column(name = "thumbnail_data", columnDefinition = "BYTEA")
    private byte[] thumbnailData;

    @Column(name = "content_type", nullable = false, length = 64)
    private String contentType;

    @Column(name = "thumbnail_content_type", length = 64)
    private String thumbnailContentType;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "alt_text", length = 255)
    private String altText;

    @Column(name = "display_order", nullable = false)
    private Integer displayOrder = 0;

    @Column(name = "is_primary", nullable = false)
    private boolean primaryImage = false;

    @Column(name = "file_size", nullable = false)
    private Long fileSize;

    @Column(name = "checksum", nullable = false, length = 64)
    private String checksum;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
