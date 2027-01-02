package com.example.demo.controller;

import com.example.demo.model.GoldRate;
import com.example.demo.model.Product;
import com.example.demo.repository.ProductRepository;
import com.example.demo.service.GoldRateService;
import com.example.demo.service.PriceService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogControllerTest {
    @Test
    void pageIncludesPricesUsingOneRateLookup() {
        ProductRepository products = mock(ProductRepository.class);
        GoldRateService rates = mock(GoldRateService.class);
        GoldRate rate = new GoldRate();
        rate.setGold24k(10000);
        rate.setGold22k(9167);
        when(rates.getPricingRate()).thenReturn(rate);
        Product product = new Product(1L, "Ring", "Gold", null, 5, 22, 2.0, 10.0);
        when(products.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(product)));
        var page = new CatalogController(products, rates, new PriceService()).catalog(0, 48, null, null).getBody();
        assertNotNull(page);
        assertEquals(1, page.items().size());
        assertTrue(page.items().get(0).price() > 0);
        verify(rates, times(1)).getPricingRate();
    }

    @Test
    void categoriesTrimFilterBlanksAndDeduplicateCaseInsensitively() {
        ProductRepository products = mock(ProductRepository.class);
        when(products.findDistinctCategories())
                .thenReturn(java.util.Arrays.asList(" Ring ", "", null, "ring", "Bangle", "  Gold "));
        var catalog = new CatalogController(products, mock(GoldRateService.class), new PriceService());
        assertEquals(List.of("Bangle", "Gold", "Ring"), catalog.categories().getBody());
    }

    @Test
    void limitsPageAndBatchSizes() {
        var catalog = new CatalogController(mock(ProductRepository.class), mock(GoldRateService.class), new PriceService());
        assertThrows(ResponseStatusException.class, () -> catalog.catalog(0, 101, null, null));
        assertThrows(ResponseStatusException.class, () -> catalog.prices(List.of()));
    }

    @Test
    void simultaneousCatalogMissesShareOneLoad() throws Exception {
        ProductRepository products = mock(ProductRepository.class);
        GoldRateService rates = mock(GoldRateService.class);
        GoldRate rate = new GoldRate();
        rate.setGold24k(10000);
        when(rates.getPricingRate()).thenReturn(rate);
        when(products.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        var catalog = new CatalogController(products, rates, new PriceService());
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(16)) {
            var futures = java.util.stream.IntStream.range(0, 32).mapToObj(i -> pool.submit(() -> {
                start.await();
                return catalog.catalog(0, 48, null, null).getBody();
            })).toList();
            start.countDown();
            for (var future : futures) assertNotNull(future.get());
        }
        verify(products, times(1)).findAll(any(Pageable.class));
        verify(rates, times(1)).getPricingRate();
    }
}
