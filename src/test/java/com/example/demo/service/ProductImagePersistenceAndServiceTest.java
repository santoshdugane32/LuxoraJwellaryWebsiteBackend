package com.example.demo.service;

import com.example.demo.dto.ProductImageMetadata;
import com.example.demo.model.Product;
import com.example.demo.repository.ProductImageRepository;
import com.example.demo.repository.ProductRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class ProductImagePersistenceAndServiceTest {

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private ProductImageRepository imageRepository;

    @Autowired
    private EntityManager em;

    private ProductImageService service;
    private Product productA;
    private Product productB;

    @BeforeEach
    void setUp() {
        service = new ProductImageService(imageRepository, productRepository, 5 * 1024 * 1024L, 5);
        productA = productRepository.saveAndFlush(
                new Product(null, "Gold Ring A", "Gold", "", 10, 22, 4.5, 8.0)
        );
        productB = productRepository.saveAndFlush(
                new Product(null, "Silver Pendant B", "Silver", "", 6, 24, 12.0, 5.0)
        );
    }

    private static byte[] createImageBytes(String format, int width, int height, Color color) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, format, out));
        return out.toByteArray();
    }

    @Test
    void storesAndRetrievesActualImageBytesWithMetadataAndThumbnail() throws Exception {
        // Draw varied pixels so PNG is larger than the 480x480 JPEG thumbnail
        BufferedImage rich = new BufferedImage(640, 640, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 640; y++) {
            for (int x = 0; x < 640; x++) {
                int r = (x * 7 + y * 13) & 0xFF;
                int g = (x * 17 ^ y * 29) & 0xFF;
                int b = (x * 3 + y * 31) & 0xFF;
                rich.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(rich, "png", pngOut));
        byte[] largePng = pngOut.toByteArray();
        ProductImageMetadata saved = service.storeValidatedImage(
                productA.getId(), largePng, "../../evil/ring-front.png", "Gold ring front", true, 0
        );

        assertEquals(productA.getId(), saved.productId());
        assertEquals("image/png", saved.contentType());
        assertEquals("ring-front.png", saved.fileName());
        assertEquals(largePng.length, saved.fileSize());
        assertTrue(saved.isPrimary());
        assertEquals("/api/products/" + productA.getId() + "/images/" + saved.id(), saved.url());
        assertEquals(saved.url() + "/thumbnail", saved.thumbnailUrl());

        em.clear();

        var binary = service.getImageBinary(productA.getId(), saved.id(), false);
        assertArrayEquals(largePng, binary.data());
        assertEquals("image/png", binary.contentType());

        var thumb = service.getImageBinary(productA.getId(), saved.id(), true);
        assertNotNull(thumb.data());
        assertTrue(thumb.data().length > 0 && thumb.data().length < largePng.length);
        assertEquals("image/jpeg", thumb.contentType());
        assertNotEquals(binary.etag(), thumb.etag());
    }

    @Test
    void isolatesProductsRejectsCrossProductLookupAndDuplicates() throws Exception {
        byte[] jpgA = createImageBytes("jpg", 200, 200, Color.YELLOW);
        byte[] jpgB = createImageBytes("jpg", 200, 200, Color.LIGHT_GRAY);

        ProductImageMetadata imgA = service.storeValidatedImage(productA.getId(), jpgA, "a.jpg", "Ring", null, null);
        ProductImageMetadata imgB = service.storeValidatedImage(productB.getId(), jpgB, "b.jpg", "Pendant", null, null);

        // Product A image cannot be read under Product B URL
        ResponseStatusException cross = assertThrows(
                ResponseStatusException.class,
                () -> service.getImageBinary(productB.getId(), imgA.id(), false)
        );
        assertEquals(HttpStatus.NOT_FOUND, cross.getStatusCode());

        // Duplicate checksum on same product is rejected with 409
        ResponseStatusException dup = assertThrows(
                ResponseStatusException.class,
                () -> service.storeValidatedImage(productA.getId(), jpgA, "a-copy.jpg", "Dup", false, null)
        );
        assertEquals(HttpStatus.CONFLICT, dup.getStatusCode());

        // Same image bytes on a DIFFERENT product are allowed
        ProductImageMetadata imgBonA = service.storeValidatedImage(productB.getId(), jpgA, "shared.jpg", "Shared", false, null);
        assertEquals(productB.getId(), imgBonA.productId());
        assertNotEquals(imgA.id(), imgBonA.id());

        // Catalog batch summary maps each product strictly to its own primary image
        Map<Long, ProductImageService.CatalogImageSummary> summaries =
                service.getCatalogImageSummaries(List.of(productA.getId(), productB.getId()));
        assertEquals(imgA.id(), summaries.get(productA.getId()).primaryImageId());
        assertEquals(1, summaries.get(productA.getId()).imageCount());
        assertEquals(imgB.id(), summaries.get(productB.getId()).primaryImageId());
        assertEquals(2, summaries.get(productB.getId()).imageCount());
    }

    @Test
    void enforcesPrimarySelectionDeterministicReorderingAndPromotionOnDelete() throws Exception {
        byte[] b1 = createImageBytes("jpg", 120, 120, Color.RED);
        byte[] b2 = createImageBytes("jpg", 120, 120, Color.GREEN);
        byte[] b3 = createImageBytes("jpg", 120, 120, Color.BLUE);

        ProductImageMetadata m1 = service.storeValidatedImage(productA.getId(), b1, "1.jpg", "One", null, null);
        ProductImageMetadata m2 = service.storeValidatedImage(productA.getId(), b2, "2.jpg", "Two", null, null);
        ProductImageMetadata m3 = service.storeValidatedImage(productA.getId(), b3, "3.jpg", "Three", null, null);

        assertTrue(m1.isPrimary());
        assertFalse(m2.isPrimary());
        assertFalse(m3.isPrimary());

        // Switch primary to m2
        service.setPrimaryImage(productA.getId(), m2.id());
        var afterPrimary = service.getProductGallery(productA.getId());
        assertEquals(1, afterPrimary.stream().filter(ProductImageMetadata::isPrimary).count());
        assertTrue(afterPrimary.stream().anyMatch(i -> i.id().equals(m2.id()) && i.isPrimary()));

        // Reorder deterministically to [m3, m1, m2]
        var reordered = service.reorderImages(productA.getId(), List.of(m3.id(), m1.id(), m2.id()));
        assertEquals(List.of(m3.id(), m1.id(), m2.id()), reordered.stream().map(ProductImageMetadata::id).toList());
        assertEquals(List.of(0, 1, 2), reordered.stream().map(ProductImageMetadata::displayOrder).toList());

        // Reject incomplete reorder list
        assertThrows(ResponseStatusException.class, () -> service.reorderImages(productA.getId(), List.of(m3.id(), m1.id())));

        // Deleting primary promotes lowest displayOrder remaining image (m3)
        service.deleteImage(productA.getId(), m2.id());
        var afterDelete = service.getProductGallery(productA.getId());
        assertEquals(List.of(m3.id(), m1.id()), afterDelete.stream().map(ProductImageMetadata::id).toList());
        assertTrue(afterDelete.get(0).isPrimary());
    }

    @Test
    void rejectsUnsupportedFormatsOversizedFilesAndUnknownProducts() {
        byte[] svg = "<svg xmlns='http://www.w3.org/2000/svg'></svg>".getBytes(StandardCharsets.UTF_8);
        byte[] html = "<html><body>evil</body></html>".getBytes(StandardCharsets.UTF_8);
        byte[] oversized = new byte[6 * 1024 * 1024];

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(
                ResponseStatusException.class,
                () -> service.storeValidatedImage(productA.getId(), svg, "x.svg", "svg", false, null)
        ).getStatusCode());

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(
                ResponseStatusException.class,
                () -> service.storeValidatedImage(productA.getId(), html, "fake.jpg", "html", false, null)
        ).getStatusCode());

        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, assertThrows(
                ResponseStatusException.class,
                () -> service.storeValidatedImage(productA.getId(), oversized, "big.jpg", "big", false, null)
        ).getStatusCode());

        byte[] valid = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, 1};
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(
                ResponseStatusException.class,
                () -> service.storeValidatedImage(999999L, valid, "ok.jpg", "missing", false, null)
        ).getStatusCode());
    }

    @Test
    void reportsAccurateStorageStats() throws Exception {
        byte[] jpg = createImageBytes("jpg", 100, 100, Color.ORANGE);
        service.storeValidatedImage(productA.getId(), jpg, "ring.jpg", "Ring", true, 0);

        var stats = service.getStorageStats();
        assertEquals(1, stats.totalImages());
        assertEquals(jpg.length, stats.totalBytes());
        assertEquals(2, stats.productsTotal());
        assertEquals(1, stats.productsWithImages());
        assertEquals(1, stats.productsWithoutImages());
        assertEquals(List.of(), stats.missingPrimaryProductIds());
    }
}
