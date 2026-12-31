package com.example.demo.controller;

import com.example.demo.model.Cart;
import com.example.demo.model.GoldRate;
import com.example.demo.model.Product;
import com.example.demo.repository.CartRepository;
import com.example.demo.repository.ProductRepository;
import com.example.demo.service.CartService;
import com.example.demo.service.GoldRateService;
import com.example.demo.service.PriceService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CartControllerTest {

    @Test
    void addToCartDelegatesToCartServiceIgnoringClientPrice() {
        CartService cartService = mock(CartService.class);
        CartController controller = new CartController(cartService);

        Cart spoofed = new Cart();
        spoofed.setProductId(5L);
        spoofed.setQuantity(2);
        spoofed.setPrice(1.0);
        spoofed.setProductName("Spoofed Name");

        Cart trusted = new Cart(1L, "user@example.com", 5L, "Real Gold Ring", 50000.0, "img.png", 2);
        when(cartService.addToCart(5L, 2, "user@example.com")).thenReturn(trusted);

        Cart result = controller.addToCart(
                spoofed,
                new UsernamePasswordAuthenticationToken("user@example.com", null, List.of())
        );

        verify(cartService).addToCart(5L, 2, "user@example.com");
        assertEquals(50000.0, result.getPrice());
        assertEquals("Real Gold Ring", result.getProductName());
    }

    @Test
    void cartServiceNormalizesEmailAndEnforcesCombinedQuantityLimits() {
        CartRepository cartRepo = mock(CartRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        GoldRateService goldRateService = mock(GoldRateService.class);
        PriceService priceService = mock(PriceService.class);
        CartService service = new CartService(cartRepo, productRepo, goldRateService, priceService);

        Product product = new Product(5L, "Ring", "Gold", "img.png", 200, 22, 5.0, 10.0);
        when(productRepo.findById(5L)).thenReturn(Optional.of(product));

        Cart existing = new Cart(1L, "user@example.com", 5L, "Ring", 50000.0, "img.png", 60);
        when(cartRepo.findByUserEmail("user@example.com")).thenReturn(List.of(existing));

        ResponseStatusException overMax = assertThrows(ResponseStatusException.class,
                () -> service.addToCart(5L, 41, "  USER@Example.COM  "));
        assertEquals(HttpStatus.BAD_REQUEST, overMax.getStatusCode());

        product.setStock(5);
        existing.setQuantity(3);
        ResponseStatusException overStock = assertThrows(ResponseStatusException.class,
                () -> service.addToCart(5L, 3, "USER@example.com"));
        assertEquals(HttpStatus.BAD_REQUEST, overStock.getStatusCode());
        assertEquals("Insufficient stock", overStock.getReason());
        verify(cartRepo, never()).save(any());
    }

    @Test
    void cartServiceMapsPricingExceptionsToSafeBadRequest() {
        CartRepository cartRepo = mock(CartRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        GoldRateService goldRateService = mock(GoldRateService.class);
        PriceService priceService = mock(PriceService.class);
        CartService service = new CartService(cartRepo, productRepo, goldRateService, priceService);

        Product product = new Product(5L, "Ring", "Gold", "img.png", 10, 22, 5.0, 10.0);
        GoldRate rate = new GoldRate();
        rate.setGold24k(10000);
        when(productRepo.findById(5L)).thenReturn(Optional.of(product));
        when(cartRepo.findByUserEmail("user@example.com")).thenReturn(List.of());
        when(goldRateService.getPricingRate()).thenReturn(rate);

        when(priceService.calculatePrice(product, rate))
                .thenThrow(new IllegalArgumentException("internal detail"));
        ResponseStatusException illegal = assertThrows(ResponseStatusException.class,
                () -> service.addToCart(5L, 1, "user@example.com"));
        assertEquals(HttpStatus.BAD_REQUEST, illegal.getStatusCode());
        assertEquals("Invalid product pricing parameters", illegal.getReason());

        org.mockito.Mockito.doThrow(new ArithmeticException("overflow"))
                .when(priceService).calculatePrice(product, rate);
        ResponseStatusException arith = assertThrows(ResponseStatusException.class,
                () -> service.addToCart(5L, 1, "user@example.com"));
        assertEquals(HttpStatus.BAD_REQUEST, arith.getStatusCode());
        assertEquals("Invalid product pricing parameters", arith.getReason());
    }

    @Test
    void cartServiceRemoveItemValidatesInputAuthAndCaseInsensitiveOwnership() {
        CartRepository cartRepo = mock(CartRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        GoldRateService goldRateService = mock(GoldRateService.class);
        PriceService priceService = mock(PriceService.class);
        CartService service = new CartService(cartRepo, productRepo, goldRateService, priceService);

        ResponseStatusException missingAuth = assertThrows(ResponseStatusException.class,
                () -> service.removeItem(1L, "   "));
        assertEquals(HttpStatus.UNAUTHORIZED, missingAuth.getStatusCode());

        ResponseStatusException badId = assertThrows(ResponseStatusException.class,
                () -> service.removeItem(0L, "user@example.com"));
        assertEquals(HttpStatus.BAD_REQUEST, badId.getStatusCode());

        ResponseStatusException nullId = assertThrows(ResponseStatusException.class,
                () -> service.removeItem(null, "user@example.com"));
        assertEquals(HttpStatus.BAD_REQUEST, nullId.getStatusCode());

        Cart owned = new Cart(7L, "User@Example.com", 5L, "Ring", 50000.0, "img.png", 1);
        when(cartRepo.findById(7L)).thenReturn(Optional.of(owned));

        ResponseStatusException forbidden = assertThrows(ResponseStatusException.class,
                () -> service.removeItem(7L, "other@example.com"));
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode());

        service.removeItem(7L, "  user@example.COM ");
        verify(cartRepo).delete(owned);
    }
}
