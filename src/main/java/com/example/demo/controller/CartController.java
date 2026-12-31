package com.example.demo.controller;

import com.example.demo.model.Cart;
import com.example.demo.service.CartService;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/cart")
public class CartController {

    private final CartService cartService;

    public CartController(CartService cartService) {
        this.cartService = cartService;
    }

    private String requireAuthentication(Authentication auth) {
        if (auth == null
                || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Please log in to access your cart"
            );
        }

        return auth.getName();
    }

    // ADD ITEM TO CART
    @PostMapping("/add")
    public Cart addToCart(
            @RequestBody Cart cart,
            Authentication auth) {

        String email = requireAuthentication(auth);

        if (cart == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Cart item is required"
            );
        }

        // Delegate to CartService so price, stock, product name, and image are derived server-side.
        return cartService.addToCart(
                cart.getProductId(),
                cart.getQuantity(),
                email
        );
    }

    // GET THE LOGGED-IN USER'S CART
    @GetMapping
    public List<Cart> getCartItems(Authentication auth) {
        String email = requireAuthentication(auth);
        return cartService.getCartItems(email);
    }

    // REMOVE ITEM FROM THE LOGGED-IN USER'S CART
    @DeleteMapping("/{id}")
    public void removeItem(
            @PathVariable Long id,
            Authentication auth) {

        String email = requireAuthentication(auth);
        cartService.removeItem(id, email);
    }
}
