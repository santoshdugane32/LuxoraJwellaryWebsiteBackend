package com.example.demo.controller;

import com.example.demo.service.ProductImageService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/product-images")
@PreAuthorize("hasRole('ADMIN')")
public class AdminProductImageController {

    private final ProductImageService imageService;

    public AdminProductImageController(ProductImageService imageService) {
        this.imageService = imageService;
    }

    @GetMapping("/stats")
    public ProductImageService.StorageStats stats() {
        return imageService.getStorageStats();
    }
}
