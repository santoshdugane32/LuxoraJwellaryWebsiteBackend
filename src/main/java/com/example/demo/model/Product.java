
package com.example.demo.model;

import jakarta.persistence.Entity;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Column;
import jakarta.persistence.FetchType;
import jakarta.validation.constraints.Size;
import org.hibernate.annotations.BatchSize;
import java.util.ArrayList;
import java.util.List;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class Product {

    public Product(Long id, String name, String category, String imageUrl, Integer stock,
                   Integer purity, Double weightInGrams, Double makingChargePercent) {
        this.id = id;
        this.name = name;
        this.category = category;
        this.imageUrl = imageUrl;
        this.stock = stock;
        this.purity = purity;
        this.weightInGrams = weightInGrams;
        this.makingChargePercent = makingChargePercent;
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank(message = "Product name is required")
    private String name;

    @NotBlank(message = "Product category is required")
    private String category;

    private String imageUrl;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "product_gallery_images", joinColumns = @JoinColumn(name = "product_id"))
    @OrderColumn(name = "image_index")
    @Column(name = "image_url", length = 1000)
    @BatchSize(size = 64)
    @Size(max = 5)
    private List<@Size(max = 1000) String> galleryImages = new ArrayList<>();

    @NotNull(message = "Stock is required")
    @Min(value = 0, message = "Stock cannot be negative")
    private Integer stock;

    private Integer purity;

    @NotNull
    @DecimalMin(value = "0.0", inclusive = false,
            message = "Weight must be greater than zero")
    private Double weightInGrams;

    @NotNull
    @DecimalMin(value = "0.0", message = "Making charge cannot be negative")
    private Double makingChargePercent;
}
