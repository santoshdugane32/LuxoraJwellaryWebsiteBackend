package com.example.demo.service;

import com.example.demo.model.Cart;
import com.example.demo.model.GoldRate;
import com.example.demo.model.Product;
import com.example.demo.repository.CartRepository;
import com.example.demo.repository.ProductRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;

@Service
public class CartService {

    private final CartRepository cartRepository;
    private final ProductRepository productRepository;
    private final GoldRateService goldRateService;
    private final PriceService priceService;

    public CartService(
            CartRepository cartRepository,
            ProductRepository productRepository,
            GoldRateService goldRateService,
            PriceService priceService) {

        this.cartRepository = cartRepository;
        this.productRepository = productRepository;
        this.goldRateService = goldRateService;
        this.priceService = priceService;
    }

    private String normalizeEmail(String userEmail) {
        if (userEmail == null || userEmail.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }
        return userEmail.trim().toLowerCase(Locale.ROOT);
    }

    // ADD ITEM TO CART
    @Transactional
    public Cart addToCart(
            Long productId,
            int quantity,
            String userEmail) {

        String normalizedEmail = normalizeEmail(userEmail);

        if (productId == null || productId <= 0 || quantity <= 0 || quantity > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid product ID or quantity"
            );
        }

        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Product not found"
                ));

        List<Cart> existingItems = cartRepository.findByUserEmail(normalizedEmail);
        long existingQuantity = 0L;
        if (existingItems != null) {
            for (Cart existing : existingItems) {
                if (existing != null && productId.equals(existing.getProductId())) {
                    existingQuantity += Math.max(0, existing.getQuantity());
                }
            }
        }

        long combinedQuantity;
        try {
            combinedQuantity = Math.addExact(existingQuantity, (long) quantity);
        } catch (ArithmeticException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid product quantity"
            );
        }

        if (combinedQuantity > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Maximum quantity per product is 100"
            );
        }

        if (product.getStock() == null
                || product.getStock() < combinedQuantity) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Insufficient stock"
            );
        }

        GoldRate rate = goldRateService.getPricingRate();

        if (rate == null) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Gold rate is currently unavailable"
            );
        }

        long unitPrice;
        try {
            unitPrice = priceService.calculatePrice(product, rate);
        } catch (IllegalArgumentException | ArithmeticException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid product pricing parameters"
            );
        }

        if (unitPrice <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid product price"
            );
        }

        Cart cart = new Cart();
        cart.setUserEmail(normalizedEmail);
        cart.setProductId(product.getId());
        cart.setProductName(product.getName());
        cart.setPrice((double) unitPrice);
        cart.setImage(product.getImageUrl());
        cart.setQuantity(quantity);

        return cartRepository.save(cart);
    }

    // GET THE LOGGED-IN USER'S CART
    public List<Cart> getCartItems(String userEmail) {
        return cartRepository.findByUserEmail(normalizeEmail(userEmail));
    }

    // REMOVE AN ITEM FROM THE LOGGED-IN USER'S CART
    @Transactional
    public void removeItem(Long cartId, String userEmail) {

        String normalizedEmail = normalizeEmail(userEmail);

        if (cartId == null || cartId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid cart item ID"
            );
        }

        Cart cart = cartRepository.findById(cartId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Cart item not found"
                ));

        String ownerEmail = cart.getUserEmail() == null
                ? null
                : cart.getUserEmail().trim();

        if (ownerEmail == null || !normalizedEmail.equalsIgnoreCase(ownerEmail)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You cannot remove another user's cart item"
            );
        }

        cartRepository.delete(cart);
    }
}