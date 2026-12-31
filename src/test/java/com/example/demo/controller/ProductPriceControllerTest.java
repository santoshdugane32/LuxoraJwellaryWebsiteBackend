package com.example.demo.controller;

import com.example.demo.model.GoldRate;
import com.example.demo.model.Product;
import com.example.demo.repository.ProductRepository;
import com.example.demo.service.GoldRateService;
import com.example.demo.service.PriceService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductPriceControllerTest {

    @Test
    void noCrossOriginAnnotationPresent() {
        assertFalse(ProductPriceController.class.isAnnotationPresent(CrossOrigin.class));
    }

    @Test
    void getPriceRejectsNullOrNonPositiveProductId() {
        ProductRepository productRepo = mock(ProductRepository.class);
        GoldRateService goldRateService = mock(GoldRateService.class);
        PriceService priceService = mock(PriceService.class);
        ProductPriceController controller = new ProductPriceController(productRepo, goldRateService, priceService);

        for (Long badId : new Long[]{null, 0L, -5L}) {
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> controller.getPrice(badId));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
            assertEquals("Invalid product ID", ex.getReason());
        }
    }

    @Test
    void getPriceReturns404WhenProductMissingAnd503WhenRateUnavailable() {
        ProductRepository productRepo = mock(ProductRepository.class);
        GoldRateService goldRateService = mock(GoldRateService.class);
        PriceService priceService = mock(PriceService.class);
        ProductPriceController controller = new ProductPriceController(productRepo, goldRateService, priceService);

        when(productRepo.findById(99L)).thenReturn(Optional.empty());
        ResponseStatusException notFound = assertThrows(ResponseStatusException.class,
                () -> controller.getPrice(99L));
        assertEquals(HttpStatus.NOT_FOUND, notFound.getStatusCode());

        Product product = new Product(1L, "Ring", "Gold", null, 5, 22, 5.0, 10.0);
        when(productRepo.findById(1L)).thenReturn(Optional.of(product));
        when(goldRateService.getPricingRate()).thenReturn(null);
        ResponseStatusException unavailable = assertThrows(ResponseStatusException.class,
                () -> controller.getPrice(1L));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, unavailable.getStatusCode());
    }

    @Test
    void getPriceMapsPricingExceptionsToSafeBadRequest() {
        ProductRepository productRepo = mock(ProductRepository.class);
        GoldRateService goldRateService = mock(GoldRateService.class);
        PriceService priceService = mock(PriceService.class);
        ProductPriceController controller = new ProductPriceController(productRepo, goldRateService, priceService);

        Product product = new Product(1L, "Ring", "Gold", null, 5, 22, 5.0, 10.0);
        GoldRate rate = new GoldRate();
        rate.setGold24k(10000);
        when(productRepo.findById(1L)).thenReturn(Optional.of(product));
        when(goldRateService.getPricingRate()).thenReturn(rate);

        when(priceService.calculatePrice(product, rate))
                .thenThrow(new IllegalArgumentException("secret message"));
        ResponseStatusException illegal = assertThrows(ResponseStatusException.class,
                () -> controller.getPrice(1L));
        assertEquals(HttpStatus.BAD_REQUEST, illegal.getStatusCode());
        assertEquals("Invalid product pricing parameters", illegal.getReason());

        org.mockito.Mockito.doThrow(new ArithmeticException("Long overflow"))
                .when(priceService).calculatePrice(product, rate);
        ResponseStatusException arith = assertThrows(ResponseStatusException.class,
                () -> controller.getPrice(1L));
        assertEquals(HttpStatus.BAD_REQUEST, arith.getStatusCode());
        assertEquals("Invalid product pricing parameters", arith.getReason());
    }

    @Test
    void getPriceReturnsCalculatedPrice() {
        ProductRepository productRepo = mock(ProductRepository.class);
        GoldRateService goldRateService = mock(GoldRateService.class);
        PriceService priceService = new PriceService();
        ProductPriceController controller = new ProductPriceController(productRepo, goldRateService, priceService);

        Product product = new Product(7L, "Necklace", "Gold", null, 5, 22, 10.0, 10.0);
        GoldRate rate = new GoldRate();
        rate.setGold24k(10000);
        rate.setGold22k(9000);
        when(productRepo.findById(7L)).thenReturn(Optional.of(product));
        when(goldRateService.getPricingRate()).thenReturn(rate);

        assertEquals(101970L, controller.getPrice(7L));
    }
}
