
package com.example.demo.controller;

import com.example.demo.model.Product;
import com.example.demo.repository.ProductRepository;
import com.example.demo.service.ProductService;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/products")
public class ProductController {

    private final ProductRepository repository;
    private final ProductService productService;

    public ProductController(
            ProductRepository repository,
            ProductService productService) {
        this.repository = repository;
        this.productService = productService;
    }

    // PUBLIC API - GET ALL PRODUCTS
    @GetMapping
    public List<Product> getAll() {
        return productService.getAllProducts();
    }

    // PUBLIC API - EXPLORE PRODUCTS
    @GetMapping("/explore")
    public List<Product> explore(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String keyword
    ) {
        boolean hasCategory =
                category != null && !category.isBlank();

        boolean hasKeyword =
                keyword != null && !keyword.isBlank();

        if (hasCategory && hasKeyword) {
            return repository.searchByCategoryAndName(
                    category.trim(), keyword.trim()
            );
        }

        if (hasKeyword) {
            return repository.searchByName(keyword.trim());
        }

        if (hasCategory) {
            return productService.getProductsByCategory(category);
        }

        return productService.getAllProducts();
    }

    // PUBLIC API - GET PRODUCT BY ID
    @GetMapping("/{id:\\d+}")
    public Product getById(@PathVariable Long id) {
        return productService.getProductById(id);
    }

    // ADMIN API - ADD PRODUCT
    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Product addProduct(@Valid @RequestBody Product product) {
        validateProduct(product);
        return productService.addProduct(product);
    }

    // ADMIN API - UPDATE PRODUCT
    @PutMapping("/{id:\\d+}")
    @PreAuthorize("hasRole('ADMIN')")
    public Product updateProduct(
            @PathVariable Long id,
            @Valid @RequestBody Product product
    ) {
        validateProduct(product);
        return productService.updateProduct(id, product);
    }

    // ADMIN API - DELETE PRODUCT
    @DeleteMapping("/{id:\\d+}")
    @PreAuthorize("hasRole('ADMIN')")
    public void deleteProduct(@PathVariable Long id) {
        productService.deleteProduct(id);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidationException(
            MethodArgumentNotValidException ex
    ) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(error -> error.getDefaultMessage() != null
                        ? error.getDefaultMessage()
                        : error.getField() + " is invalid")
                .orElse("Invalid product details");

        return ResponseEntity.badRequest().body(Map.of(
                "status", HttpStatus.BAD_REQUEST.value(),
                "error", "Bad Request",
                "message", message
        ));
    }

    private void validateProduct(Product product) {
        if (product == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Product details are required"
            );
        }

        if (product.getName() == null || product.getName().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Product name is required"
            );
        }

        if (product.getCategory() == null
                || product.getCategory().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Product category is required"
            );
        }

        if (product.getStock() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Stock is required"
            );
        }

        if (product.getStock() < 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Stock cannot be negative"
            );
        }

        if (product.getWeightInGrams() == null
                || !Double.isFinite(product.getWeightInGrams())
                || product.getWeightInGrams() <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Weight must be greater than zero"
            );
        }

        if (product.getMakingChargePercent() == null
                || !Double.isFinite(product.getMakingChargePercent())
                || product.getMakingChargePercent() < 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Making charge cannot be negative"
            );
        }

        if (product.getPurity() != null
                && (product.getPurity() < 1 || product.getPurity() > 24)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Purity must be between 1 and 24"
            );
        }
    }
}
