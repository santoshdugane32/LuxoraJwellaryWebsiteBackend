package com.example.demo.service;

import com.example.demo.dto.ProductImageMetadata;
import com.example.demo.dto.UpdateProductImageRequest;
import com.example.demo.model.Product;
import com.example.demo.model.ProductImage;
import com.example.demo.repository.ProductImageRepository;
import com.example.demo.repository.ProductRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class ProductImageService {

    private static final int THUMBNAIL_MAX_PX = 480;
    private static final int MAX_ALT_TEXT_LENGTH = 255;

    private final ProductImageRepository imageRepository;
    private final ProductRepository productRepository;
    private final long maxSizeBytes;
    private final int maxImagesPerProduct;

    public record ProductImageBinary(byte[] data, String contentType, String checksum, String fileName, String etag) {}

    public record CatalogImageSummary(
            Long primaryImageId,
            String primaryImageUrl,
            String primaryThumbnailUrl,
            int imageCount
    ) {}

    public record BatchUploadResult(
            List<ProductImageMetadata> uploaded,
            List<Map<String, String>> duplicates,
            List<Map<String, String>> failed
    ) {}

    public record StorageStats(
            long totalImages,
            long totalBytes,
            long productsTotal,
            long productsWithImages,
            long productsWithoutImages,
            List<Long> missingPrimaryProductIds
    ) {}

    public ProductImageService(
            ProductImageRepository imageRepository,
            ProductRepository productRepository,
            @Value("${app.product-images.max-size-bytes:5242880}") long maxSizeBytes,
            @Value("${app.product-images.max-per-product:12}") int maxImagesPerProduct
    ) {
        this.imageRepository = imageRepository;
        this.productRepository = productRepository;
        this.maxSizeBytes = maxSizeBytes;
        this.maxImagesPerProduct = maxImagesPerProduct;
    }

    /**
     * Validates image format strictly by magic bytes (never trusts client MIME or extension).
     */
    public static String detectSupportedImageContentType(byte[] data) {
        if (data == null || data.length < 12) {
            return null;
        }
        // JPEG: FF D8 FF
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if ((data[0] & 0xFF) == 0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47
                && data[4] == 0x0D && data[5] == 0x0A && data[6] == 0x1A && data[7] == 0x0A) {
            return "image/png";
        }
        // WebP: RIFF....WEBP
        if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return "image/webp";
        }
        // AVIF: ....ftyp(avif|avis|mif1|msf1)
        if (data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p') {
            String brand = new String(Arrays.copyOfRange(data, 8, 12), StandardCharsets.US_ASCII);
            if ("avif".equals(brand) || "avis".equals(brand) || "mif1".equals(brand) || "msf1".equals(brand)) {
                return "image/avif";
            }
        }
        return null;
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    public static String sanitizeFileName(String original, String validatedContentType) {
        String ext = switch (validatedContentType) {
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            case "image/avif" -> ".avif";
            default -> ".jpg";
        };
        if (original == null || original.isBlank()) {
            return "product-image" + ext;
        }
        String normalized = original.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        String base = slash >= 0 ? normalized.substring(slash + 1) : normalized;
        base = base.replaceAll("[\\p{Cntrl}]", "")
                .replace("..", "")
                .replaceAll("[^a-zA-Z0-9._-]", "-")
                .replaceAll("-+", "-")
                .replaceAll("^-+|-+$", "");
        if (base.isEmpty()) {
            return "product-image" + ext;
        }
        if (base.length() > 120) {
            int dot = base.lastIndexOf('.');
            String suffix = dot > 0 && base.length() - dot <= 8 ? base.substring(dot) : ext;
            base = base.substring(0, Math.max(1, 120 - suffix.length())) + suffix;
        }
        String lower = base.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".jpg") && !lower.endsWith(".jpeg") && !lower.endsWith(".png")
                && !lower.endsWith(".webp") && !lower.endsWith(".avif")) {
            base = base + ext;
        }
        return base;
    }

    private static String sanitizeAltText(String altText, String fallbackProductName) {
        if (altText != null) {
            String trimmed = altText.replaceAll("[\\p{Cntrl}]", " ").trim();
            if (!trimmed.isEmpty()) {
                return trimmed.length() > MAX_ALT_TEXT_LENGTH
                        ? trimmed.substring(0, MAX_ALT_TEXT_LENGTH)
                        : trimmed;
            }
        }
        if (fallbackProductName == null || fallbackProductName.isBlank()) {
            return "Luxora jewellery product image";
        }
        String fallback = fallbackProductName.trim();
        return fallback.length() > MAX_ALT_TEXT_LENGTH
                ? fallback.substring(0, MAX_ALT_TEXT_LENGTH)
                : fallback;
    }

    private static byte[] tryGenerateThumbnail(byte[] originalBytes, String contentType) {
        if (!"image/jpeg".equals(contentType) && !"image/png".equals(contentType)) {
            return null;
        }
        try {
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(originalBytes));
            if (source == null || source.getWidth() <= 0 || source.getHeight() <= 0) {
                return null;
            }
            int w = source.getWidth();
            int h = source.getHeight();
            if (w <= THUMBNAIL_MAX_PX && h <= THUMBNAIL_MAX_PX && originalBytes.length <= 120_000) {
                return null; // Already compact; reuse primary binary for thumbnail endpoint.
            }
            double scale = Math.min(1.0, (double) THUMBNAIL_MAX_PX / Math.max(w, h));
            int targetW = Math.max(1, (int) Math.round(w * scale));
            int targetH = Math.max(1, (int) Math.round(h * scale));

            BufferedImage scaled = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = scaled.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, targetW, targetH);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(source, 0, 0, targetW, targetH, null);
            g.dispose();

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(scaled, "jpg", out)) {
                return null;
            }
            byte[] thumb = out.toByteArray();
            return thumb.length > 0 && thumb.length < originalBytes.length ? thumb : null;
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }

    @Transactional
    public ProductImageMetadata uploadImage(
            Long productId,
            MultipartFile file,
            String altText,
            Boolean requestedPrimary,
            Integer requestedOrder
    ) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image file is required");
        }
        if (file.getSize() > maxSizeBytes) {
            throw new ResponseStatusException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "Image file exceeds maximum allowed size of " + maxSizeBytes + " bytes"
            );
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unable to read uploaded image");
        }
        return storeValidatedImage(productId, bytes, file.getOriginalFilename(), altText, requestedPrimary, requestedOrder);
    }

    @Transactional
    public ProductImageMetadata storeValidatedImage(
            Long productId,
            byte[] bytes,
            String originalFileName,
            String altText,
            Boolean requestedPrimary,
            Integer requestedOrder
    ) {
        if (productId == null || productId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid product ID");
        }
        if (bytes == null || bytes.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image file is empty");
        }
        if (bytes.length > maxSizeBytes) {
            throw new ResponseStatusException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "Image file exceeds maximum allowed size of " + maxSizeBytes + " bytes"
            );
        }
        String contentType = detectSupportedImageContentType(bytes);
        if (contentType == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported image format. Allowed formats: JPEG, PNG, WebP, AVIF"
            );
        }

        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));

        String checksum = sha256Hex(bytes);
        if (imageRepository.existsByProductIdAndChecksum(productId, checksum)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Duplicate image already exists for this product"
            );
        }

        long existingCount = imageRepository.countByProductId(productId);
        if (existingCount >= maxImagesPerProduct) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Maximum of " + maxImagesPerProduct + " images per product reached"
            );
        }

        boolean shouldBePrimary = Boolean.TRUE.equals(requestedPrimary) || existingCount == 0;
        if (shouldBePrimary) {
            imageRepository.clearPrimaryForProduct(productId);
            product = productRepository.findById(productId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        }

        int displayOrder = requestedOrder != null && requestedOrder >= 0
                ? requestedOrder
                : imageRepository.findMaxDisplayOrderByProductId(productId) + 1;

        byte[] thumbnail = tryGenerateThumbnail(bytes, contentType);

        ProductImage entity = new ProductImage();
        entity.setProduct(product);
        entity.setImageData(bytes);
        entity.setThumbnailData(thumbnail);
        entity.setContentType(contentType);
        entity.setThumbnailContentType(thumbnail != null ? "image/jpeg" : null);
        entity.setFileName(sanitizeFileName(originalFileName, contentType));
        entity.setAltText(sanitizeAltText(altText, product.getName()));
        entity.setDisplayOrder(displayOrder);
        entity.setPrimaryImage(shouldBePrimary);
        entity.setFileSize((long) bytes.length);
        entity.setChecksum(checksum);
        entity.setCreatedAt(Instant.now());

        try {
            ProductImage saved = imageRepository.saveAndFlush(entity);
            return ProductImageMetadata.fromProjection(
                    saved.getId(),
                    product.getId(),
                    saved.getContentType(),
                    saved.getFileName(),
                    saved.getAltText(),
                    saved.getDisplayOrder(),
                    saved.isPrimaryImage(),
                    saved.getFileSize(),
                    saved.getChecksum(),
                    saved.getCreatedAt()
            );
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Duplicate image or conflicting primary image state"
            );
        }
    }

    @Transactional
    public BatchUploadResult uploadImages(Long productId, List<MultipartFile> files, String altText) {
        if (files == null || files.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "At least one image file is required");
        }
        if (files.size() > maxImagesPerProduct) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Upload at most " + maxImagesPerProduct + " images per request"
            );
        }
        if (!productRepository.existsById(productId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }

        List<ProductImageMetadata> uploaded = new ArrayList<>();
        List<Map<String, String>> duplicates = new ArrayList<>();
        List<Map<String, String>> failed = new ArrayList<>();

        for (MultipartFile file : files) {
            String rawName = file == null || file.getOriginalFilename() == null ? "unnamed" : file.getOriginalFilename();
            try {
                uploaded.add(uploadImage(productId, file, altText, false, null));
            } catch (ResponseStatusException ex) {
                Map<String, String> entry = new LinkedHashMap<>();
                entry.put("fileName", sanitizeFileName(rawName, "image/jpeg"));
                entry.put("reason", ex.getReason() != null ? ex.getReason() : "Upload rejected");
                if (ex.getStatusCode() == HttpStatus.CONFLICT) {
                    duplicates.add(entry);
                } else {
                    failed.add(entry);
                }
            }
        }

        return new BatchUploadResult(uploaded, duplicates, failed);
    }

    @Transactional(readOnly = true)
    public List<ProductImageMetadata> getProductGallery(Long productId) {
        if (productId == null || productId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid product ID");
        }
        if (!productRepository.existsById(productId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        return imageRepository.findMetadataByProductId(productId).stream()
                .map(ProductImageService::toMetadata)
                .toList();
    }

    @Transactional(readOnly = true)
    public ProductImageBinary getImageBinary(Long productId, Long imageId, boolean thumbnail) {
        if (productId == null || productId <= 0 || imageId == null || imageId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid product or image ID");
        }
        ProductImage image = imageRepository.findByIdAndProductId(imageId, productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product image not found"));

        if (thumbnail && image.getThumbnailData() != null && image.getThumbnailData().length > 0) {
            String thumbType = image.getThumbnailContentType() != null
                    ? image.getThumbnailContentType()
                    : "image/jpeg";
            return new ProductImageBinary(
                    image.getThumbnailData(),
                    thumbType,
                    image.getChecksum(),
                    image.getFileName(),
                    "\"" + image.getChecksum() + "-thumb\""
            );
        }

        return new ProductImageBinary(
                image.getImageData(),
                image.getContentType(),
                image.getChecksum(),
                image.getFileName(),
                "\"" + image.getChecksum() + "\""
        );
    }

    @Transactional
    public ProductImageMetadata setPrimaryImage(Long productId, Long imageId) {
        ProductImage target = imageRepository.findByIdAndProductId(imageId, productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product image not found"));
        imageRepository.clearPrimaryForProduct(productId);
        // Re-fetch managed entity after clearAutomatically=true
        ProductImage reloaded = imageRepository.findByIdAndProductId(target.getId(), productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product image not found"));
        reloaded.setPrimaryImage(true);
        ProductImage saved = imageRepository.saveAndFlush(reloaded);
        return ProductImageMetadata.fromProjection(
                saved.getId(), productId, saved.getContentType(), saved.getFileName(),
                saved.getAltText(), saved.getDisplayOrder(), saved.isPrimaryImage(),
                saved.getFileSize(), saved.getChecksum(), saved.getCreatedAt()
        );
    }

    @Transactional
    public ProductImageMetadata updateImageMetadata(
            Long productId,
            Long imageId,
            UpdateProductImageRequest request
    ) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Update payload is required");
        }
        ProductImage target = imageRepository.findByIdAndProductId(imageId, productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product image not found"));

        if (Boolean.TRUE.equals(request.isPrimary())) {
            imageRepository.clearPrimaryForProduct(productId);
            target = imageRepository.findByIdAndProductId(imageId, productId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product image not found"));
            target.setPrimaryImage(true);
        } else if (Boolean.FALSE.equals(request.isPrimary())) {
            target.setPrimaryImage(false);
        }

        if (request.altText() != null) {
            target.setAltText(sanitizeAltText(request.altText(), target.getProduct().getName()));
        }
        if (request.displayOrder() != null) {
            if (request.displayOrder() < 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "displayOrder cannot be negative");
            }
            target.setDisplayOrder(request.displayOrder());
        }

        ProductImage saved = imageRepository.saveAndFlush(target);
        return ProductImageMetadata.fromProjection(
                saved.getId(), productId, saved.getContentType(), saved.getFileName(),
                saved.getAltText(), saved.getDisplayOrder(), saved.isPrimaryImage(),
                saved.getFileSize(), saved.getChecksum(), saved.getCreatedAt()
        );
    }

    @Transactional
    public List<ProductImageMetadata> reorderImages(Long productId, List<Long> orderedImageIds) {
        if (orderedImageIds == null || orderedImageIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "imageIds list is required");
        }
        if (!productRepository.existsById(productId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }

        List<Long> existingIds = imageRepository.findIdsByProductIdOrdered(productId);
        Set<Long> requestedSet = new HashSet<>(orderedImageIds);
        if (requestedSet.size() != orderedImageIds.size()
                || requestedSet.size() != existingIds.size()
                || !requestedSet.equals(new HashSet<>(existingIds))) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "imageIds must contain every image ID for this product exactly once"
            );
        }

        Map<Long, Integer> orderMap = new HashMap<>();
        for (int i = 0; i < orderedImageIds.size(); i++) {
            orderMap.put(orderedImageIds.get(i), i);
        }

        for (Long id : orderedImageIds) {
            ProductImage image = imageRepository.findByIdAndProductId(id, productId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid image ID for product"));
            image.setDisplayOrder(orderMap.get(id));
            imageRepository.save(image);
        }
        imageRepository.flush();

        return getProductGallery(productId);
    }

    @Transactional
    public void deleteImage(Long productId, Long imageId) {
        ProductImage target = imageRepository.findByIdAndProductId(imageId, productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product image not found"));
        boolean wasPrimary = target.isPrimaryImage();
        imageRepository.delete(target);
        imageRepository.flush();

        if (wasPrimary) {
            List<ProductImageRepository.MetadataRow> remaining = imageRepository.findMetadataByProductId(productId);
            if (!remaining.isEmpty()) {
                Long nextPrimaryId = remaining.get(0).id();
                imageRepository.findByIdAndProductId(nextPrimaryId, productId).ifPresent(next -> {
                    next.setPrimaryImage(true);
                    imageRepository.saveAndFlush(next);
                });
            }
        }
    }

    @Transactional(readOnly = true)
    public Map<Long, CatalogImageSummary> getCatalogImageSummaries(Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<ProductImageRepository.MetadataRow> rows = imageRepository.findAllMetadataByProductIds(productIds);
        if (rows.isEmpty()) {
            return Collections.emptyMap();
        }

        Map<Long, List<ProductImageRepository.MetadataRow>> grouped = new HashMap<>();
        for (ProductImageRepository.MetadataRow row : rows) {
            grouped.computeIfAbsent(row.productId(), ignored -> new ArrayList<>()).add(row);
        }

        Map<Long, CatalogImageSummary> result = new HashMap<>();
        for (Map.Entry<Long, List<ProductImageRepository.MetadataRow>> entry : grouped.entrySet()) {
            List<ProductImageRepository.MetadataRow> list = entry.getValue();
            ProductImageRepository.MetadataRow primary = list.stream()
                    .filter(r -> Boolean.TRUE.equals(r.primaryImage()))
                    .findFirst()
                    .orElse(list.get(0));
            String baseUrl = "/api/products/" + entry.getKey() + "/images/" + primary.id();
            result.put(entry.getKey(), new CatalogImageSummary(
                    primary.id(),
                    baseUrl,
                    baseUrl + "/thumbnail",
                    list.size()
            ));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public StorageStats getStorageStats() {
        long totalImages = imageRepository.count();
        long totalBytes = imageRepository.sumFileSize();
        long productsTotal = productRepository.count();
        Set<Long> withImages = new HashSet<>(imageRepository.findProductIdsWithImages());
        Set<Long> withPrimary = new HashSet<>(imageRepository.findProductIdsWithPrimaryImage());

        List<Long> missingPrimary = withImages.stream()
                .filter(id -> !withPrimary.contains(id))
                .sorted()
                .toList();

        return new StorageStats(
                totalImages,
                totalBytes,
                productsTotal,
                withImages.size(),
                Math.max(0, productsTotal - withImages.size()),
                missingPrimary
        );
    }

    private static ProductImageMetadata toMetadata(ProductImageRepository.MetadataRow row) {
        return ProductImageMetadata.fromProjection(
                row.id(),
                row.productId(),
                row.contentType(),
                row.fileName(),
                row.altText(),
                row.displayOrder() != null ? row.displayOrder() : 0,
                Boolean.TRUE.equals(row.primaryImage()),
                row.fileSize() != null ? row.fileSize() : 0L,
                row.checksum(),
                row.createdAt()
        );
    }
}
