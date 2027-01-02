package com.example.demo.repository;

import com.example.demo.model.ProductImage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProductImageRepository extends JpaRepository<ProductImage, Long> {

    /**
     * Lightweight metadata row projection — PostgreSQL never reads BYTEA TOAST pages.
     */
    record MetadataRow(
            Long id,
            Long productId,
            String contentType,
            String fileName,
            String altText,
            Integer displayOrder,
            Boolean primaryImage,
            Long fileSize,
            String checksum,
            Instant createdAt
    ) {}

    @Query("""
            SELECT new com.example.demo.repository.ProductImageRepository$MetadataRow(
                i.id, i.product.id, i.contentType, i.fileName, i.altText,
                i.displayOrder, i.primaryImage, i.fileSize, i.checksum, i.createdAt
            )
            FROM ProductImage i
            WHERE i.product.id = :productId
            ORDER BY i.displayOrder ASC, i.id ASC
            """)
    List<MetadataRow> findMetadataByProductId(@Param("productId") Long productId);

    @Query("""
            SELECT new com.example.demo.repository.ProductImageRepository$MetadataRow(
                i.id, i.product.id, i.contentType, i.fileName, i.altText,
                i.displayOrder, i.primaryImage, i.fileSize, i.checksum, i.createdAt
            )
            FROM ProductImage i
            WHERE i.product.id IN :productIds
            ORDER BY i.product.id ASC, i.displayOrder ASC, i.id ASC
            """)
    List<MetadataRow> findAllMetadataByProductIds(@Param("productIds") Collection<Long> productIds);

    Optional<ProductImage> findByIdAndProductId(Long id, Long productId);

    boolean existsByProductIdAndChecksum(Long productId, String checksum);

    long countByProductId(Long productId);

    @Query("SELECT COALESCE(MAX(i.displayOrder), -1) FROM ProductImage i WHERE i.product.id = :productId")
    int findMaxDisplayOrderByProductId(@Param("productId") Long productId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE ProductImage i SET i.primaryImage = false WHERE i.product.id = :productId AND i.primaryImage = true")
    int clearPrimaryForProduct(@Param("productId") Long productId);

    @Query("SELECT COALESCE(SUM(i.fileSize), 0) FROM ProductImage i")
    long sumFileSize();

    @Query("SELECT DISTINCT i.product.id FROM ProductImage i")
    List<Long> findProductIdsWithImages();

    @Query("SELECT DISTINCT i.product.id FROM ProductImage i WHERE i.primaryImage = true")
    List<Long> findProductIdsWithPrimaryImage();

    @Query("SELECT i.id FROM ProductImage i WHERE i.product.id = :productId ORDER BY i.displayOrder ASC, i.id ASC")
    List<Long> findIdsByProductIdOrdered(@Param("productId") Long productId);
}
