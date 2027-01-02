package com.example.demo.dto;

public record UpdateProductImageRequest(
        String altText,
        Integer displayOrder,
        Boolean isPrimary
) {}
