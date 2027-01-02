package com.example.demo.controller;

import com.example.demo.model.GoldRate;
import com.example.demo.model.Product;
import com.example.demo.repository.ProductRepository;
import com.example.demo.service.GoldRateService;
import com.example.demo.service.PriceService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/products")
public class CatalogController {
    private final ProductRepository products;
    private final GoldRateService rates;
    private final PriceService prices;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.demo.service.SharedReadCache sharedCache;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.demo.service.ProductImageService imageService;
    private record CacheKey(int page, int size, String category) {}
    private record CachedPage(CatalogPage value, long expiresAt) {}
    private final Map<CacheKey, CachedPage> cache = new LinkedHashMap<>(256, 0.75f, true);
    private final Object[] loadLocks = java.util.stream.IntStream.range(0, 64)
            .mapToObj(i -> new Object()).toArray();

    public CatalogController(ProductRepository products, GoldRateService rates, PriceService prices) {
        this.products = products;
        this.rates = rates;
        this.prices = prices;
    }

    public record CatalogItem(Long id, String name, String category, String imageUrl, List<String> galleryImages,
                              Integer stock, Integer purity, Double weightInGrams,
                              Double makingChargePercent, Long price,
                              Long primaryImageId, String primaryImageUrl,
                              String primaryThumbnailUrl, Integer imageCount) {
        public CatalogItem(Long id, String name, String category, String imageUrl, List<String> galleryImages,
                           Integer stock, Integer purity, Double weightInGrams,
                           Double makingChargePercent, Long price) {
            this(id, name, category, imageUrl, galleryImages, stock, purity, weightInGrams,
                    makingChargePercent, price, null, null, null, 0);
        }
        public CatalogItem(Long id, String name, String category, String imageUrl, Integer stock,
                           Integer purity, Double weightInGrams, Double makingChargePercent, Long price) {
            this(id, name, category, imageUrl, List.of(), stock, purity, weightInGrams,
                    makingChargePercent, price, null, null, null, 0);
        }
    }
    public record CatalogPage(List<CatalogItem> items, int page, int size, long total, int totalPages) {}

    public void clearCache() {
        synchronized (cache) {
            cache.clear();
        }
    }

    @GetMapping("/count")
    public Map<String, Long> count() { return Map.of("total", products.count()); }

    @GetMapping("/categories")
    public ResponseEntity<List<String>> categories() {
        Map<String, String> unique = new LinkedHashMap<>();
        List<String> raw = products.findDistinctCategories();
        if (raw != null) {
            for (String entry : raw) {
                if (entry == null) continue;
                String trimmed = entry.trim();
                if (trimmed.isEmpty()) continue;
                unique.putIfAbsent(trimmed.toLowerCase(java.util.Locale.ROOT), trimmed);
            }
        }
        List<String> sorted = unique.values().stream()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofSeconds(15)).cachePublic())
                .body(sorted);
    }

    @GetMapping("/page")
    public Page<Product> productPage(@RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "30") int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination");
        }
        return products.findAll(PageRequest.of(page, size, Sort.by("id")));
    }

    @GetMapping("/catalog")
    public ResponseEntity<CatalogPage> catalog(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "48") int size,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String keyword) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination");
        }
        String c = category == null ? "" : category.trim();
        String k = keyword == null ? "" : keyword.trim();
        if (c.length() > 100 || k.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search terms are too long");
        }
        CacheKey key = new CacheKey(page, size, c);
        if (k.isEmpty()) {
            CatalogPage hit = cachedPage(key);
            if (hit != null) return cachedResponse(hit);
            // Coalesce simultaneous misses without holding the cache lock during database work.
            synchronized (loadLocks[Math.floorMod(key.hashCode(), loadLocks.length)]) {
                hit = cachedPage(key);
                if (hit != null) return cachedResponse(hit);
                String sharedKey = "catalog:" + page + ":" + size + ":" + java.util.Base64.getUrlEncoder()
                        .withoutPadding().encodeToString(c.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                CatalogPage value = sharedCache == null ? null : sharedCache.get(sharedKey, CatalogPage.class);
                if (value == null) {
                    value = loadPage(page, size, c, k);
                    if (sharedCache != null && value.items().stream().allMatch(item -> item.price() != null)) {
                        sharedCache.put(sharedKey, value, Duration.ofSeconds(10));
                    }
                }
                synchronized (cache) {
                    cache.put(key, new CachedPage(value, System.nanoTime() + Duration.ofSeconds(10).toNanos()));
                    while (cache.size() > 256) cache.remove(cache.keySet().iterator().next());
                }
                return cachedResponse(value);
            }
        }
        return cachedResponse(loadPage(page, size, c, k));
    }

    private CatalogPage cachedPage(CacheKey key) {
        synchronized (cache) {
            CachedPage hit = cache.get(key);
            if (hit == null) return null;
            if (System.nanoTime() < hit.expiresAt()) return hit.value();
            cache.remove(key);
            return null;
        }
    }

    private CatalogPage loadPage(int page, int size, String c, String k) {
        var pageable = PageRequest.of(page, size, Sort.by("id"));
        Page<Product> result;
        if (!c.isEmpty() && !k.isEmpty()) result = products.findByCategoryIgnoreCaseAndNameContainingIgnoreCase(c, k, pageable);
        else if (!c.isEmpty()) result = products.findByCategoryIgnoreCase(c, pageable);
        else if (!k.isEmpty()) result = products.findByNameContainingIgnoreCase(k, pageable);
        else result = products.findAll(pageable);
        GoldRate rate;
        try {
            rate = rates.getPricingRate();
        } catch (ResponseStatusException ex) {
            if (ex.getStatusCode() != HttpStatus.SERVICE_UNAVAILABLE) throw ex;
            rate = null;
        }
        final GoldRate selectedRate = rate;
        List<Long> pageIds = result.getContent().stream().map(Product::getId).toList();
        Map<Long, com.example.demo.service.ProductImageService.CatalogImageSummary> imageSummaries =
                imageService == null || pageIds.isEmpty()
                        ? java.util.Collections.emptyMap()
                        : imageService.getCatalogImageSummaries(pageIds);
        List<CatalogItem> items = result.getContent().stream().map(p -> {
            var summary = imageSummaries.get(p.getId());
            return new CatalogItem(
                    p.getId(), p.getName(), p.getCategory(), p.getImageUrl(), p.getGalleryImages(), p.getStock(),
                    p.getPurity(), p.getWeightInGrams(), p.getMakingChargePercent(), price(p, selectedRate),
                    summary != null ? summary.primaryImageId() : null,
                    summary != null ? summary.primaryImageUrl() : null,
                    summary != null ? summary.primaryThumbnailUrl() : null,
                    summary != null ? summary.imageCount() : 0
            );
        }).toList();
        return new CatalogPage(items, page, size, result.getTotalElements(), result.getTotalPages());
    }

    private ResponseEntity<CatalogPage> cachedResponse(CatalogPage page) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofSeconds(15)).cachePublic()).body(page);
    }

    @GetMapping("/prices")
    public Map<Long, Long> prices(@RequestParam List<Long> ids) {
        if (ids.isEmpty() || ids.size() > 100 || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide up to 100 product IDs");
        }
        GoldRate rate = rates.getPricingRate();
        Map<Long, Long> result = new LinkedHashMap<>();
        for (Product product : products.findAllById(ids)) result.put(product.getId(), price(product, rate));
        return result;
    }

    private Long price(Product product, GoldRate rate) {
        try { return prices.calculatePrice(product, rate); }
        catch (IllegalArgumentException | ArithmeticException ex) { return null; }
    }
}
