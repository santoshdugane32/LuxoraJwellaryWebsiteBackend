package com.example.demo.controller;

import com.example.demo.dto.ProductImageMetadata;
import com.example.demo.dto.ReorderProductImagesRequest;
import com.example.demo.dto.UpdateProductImageRequest;
import com.example.demo.service.ProductImageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.util.List;

@RestController
@RequestMapping("/api/products/{productId:\\d+}/images")
public class ProductImageController {

    private final ProductImageService imageService;
    private final long cacheMaxAgeSeconds;

    @Autowired(required = false)
    private CatalogController catalogController;

    public ProductImageController(
            ProductImageService imageService,
            @Value("${app.product-images.cache-max-age-seconds:86400}") long cacheMaxAgeSeconds
    ) {
        this.imageService = imageService;
        this.cacheMaxAgeSeconds = cacheMaxAgeSeconds;
    }

    private void invalidateCatalogCache() {
        if (catalogController != null) {
            catalogController.clearCache();
        }
    }

    @GetMapping
    public ResponseEntity<List<ProductImageMetadata>> listGallery(@PathVariable Long productId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofSeconds(15)).cachePublic())
                .body(imageService.getProductGallery(productId));
    }

    @GetMapping("/{imageId:\\d+}")
    public ResponseEntity<byte[]> getImage(
            @PathVariable Long productId,
            @PathVariable Long imageId,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        return buildBinaryResponse(imageService.getImageBinary(productId, imageId, false), ifNoneMatch);
    }

    @GetMapping("/{imageId:\\d+}/thumbnail")
    public ResponseEntity<byte[]> getThumbnail(
            @PathVariable Long productId,
            @PathVariable Long imageId,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch
    ) {
        return buildBinaryResponse(imageService.getImageBinary(productId, imageId, true), ifNoneMatch);
    }

    private ResponseEntity<byte[]> buildBinaryResponse(
            ProductImageService.ProductImageBinary binary,
            String ifNoneMatch
    ) {
        if (ifNoneMatch != null && ifNoneMatch.trim().equals(binary.etag())) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .eTag(binary.etag())
                    .cacheControl(CacheControl.maxAge(Duration.ofSeconds(cacheMaxAgeSeconds)).cachePublic())
                    .build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(binary.contentType()))
                .contentLength(binary.data().length)
                .eTag(binary.etag())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + binary.fileName() + "\"")
                .cacheControl(CacheControl.maxAge(Duration.ofSeconds(cacheMaxAgeSeconds)).cachePublic())
                .body(binary.data());
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ProductImageMetadata> uploadImage(
            @PathVariable Long productId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "altText", required = false) String altText,
            @RequestParam(value = "isPrimary", required = false) Boolean isPrimary,
            @RequestParam(value = "displayOrder", required = false) Integer displayOrder
    ) {
        ProductImageMetadata saved = imageService.uploadImage(productId, file, altText, isPrimary, displayOrder);
        invalidateCatalogCache();
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @PostMapping(value = "/batch", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ProductImageService.BatchUploadResult> uploadBatch(
            @PathVariable Long productId,
            @RequestParam("files") List<MultipartFile> files,
            @RequestParam(value = "altText", required = false) String altText
    ) {
        ProductImageService.BatchUploadResult result = imageService.uploadImages(productId, files, altText);
        if (!result.uploaded().isEmpty()) {
            invalidateCatalogCache();
        }
        HttpStatus status = result.uploaded().isEmpty() && !result.failed().isEmpty()
                ? HttpStatus.BAD_REQUEST
                : HttpStatus.OK;
        return ResponseEntity.status(status).body(result);
    }

    @PutMapping("/{imageId:\\d+}")
    @PreAuthorize("hasRole('ADMIN')")
    public ProductImageMetadata updateImage(
            @PathVariable Long productId,
            @PathVariable Long imageId,
            @RequestBody UpdateProductImageRequest request
    ) {
        ProductImageMetadata updated = imageService.updateImageMetadata(productId, imageId, request);
        invalidateCatalogCache();
        return updated;
    }

    @PutMapping("/{imageId:\\d+}/primary")
    @PreAuthorize("hasRole('ADMIN')")
    public ProductImageMetadata setPrimary(
            @PathVariable Long productId,
            @PathVariable Long imageId
    ) {
        ProductImageMetadata updated = imageService.setPrimaryImage(productId, imageId);
        invalidateCatalogCache();
        return updated;
    }

    @PutMapping("/reorder")
    @PreAuthorize("hasRole('ADMIN')")
    public List<ProductImageMetadata> reorder(
            @PathVariable Long productId,
            @RequestBody ReorderProductImagesRequest request
    ) {
        List<ProductImageMetadata> reordered = imageService.reorderImages(
                productId,
                request == null ? null : request.imageIds()
        );
        invalidateCatalogCache();
        return reordered;
    }

    @DeleteMapping("/{imageId:\\d+}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> deleteImage(
            @PathVariable Long productId,
            @PathVariable Long imageId
    ) {
        imageService.deleteImage(productId, imageId);
        invalidateCatalogCache();
        return ResponseEntity.noContent().build();
    }
}
