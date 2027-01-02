package com.example.demo.dto;

import java.time.Instant;

/**
 * Metadata-only representation of a PostgreSQL-backed product image.
 * Never carries raw image bytes or Base64 strings.
 */
public record ProductImageMetadata(
        Long id,
        Long productId,
        String url,
        String thumbnailUrl,
        String contentType,
        String fileName,
        String altText,
        int displayOrder,
        boolean isPrimary,
        long fileSize,
        String checksum,
        Instant createdAt
) {
    public static ProductImageMetadata fromProjection(
            Long id,
            Long productId,
            String contentType,
            String fileName,
            String altText,
            int displayOrder,
            boolean isPrimary,
            long fileSize,
            String checksum,
            Instant createdAt
    ) {
        String baseUrl = "/api/products/" + productId + "/images/" + id;
        return new ProductImageMetadata(
                id,
                productId,
                baseUrl,
                baseUrl + "/thumbnail",
                contentType,
                fileName,
                altText,
                displayOrder,
                isPrimary,
                fileSize,
                checksum,
                createdAt
        );
    }
}
