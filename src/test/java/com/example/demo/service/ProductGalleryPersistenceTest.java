package com.example.demo.service;

import com.example.demo.model.Product;
import com.example.demo.repository.ProductRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class ProductGalleryPersistenceTest {
    @Autowired ProductRepository products;
    @Autowired EntityManager em;

    @Test void savesGalleryInOrder() {
        Product product = new Product(null, "Ring", "Ring", "/images/main.jpg", 3, 22, 2.0, 10.0);
        product.getGalleryImages().addAll(List.of("/images/side.jpg", "/images/detail.jpg"));
        Long id = products.saveAndFlush(product).getId();
        em.clear();
        Product loaded = products.findById(id).orElseThrow();
        assertEquals(List.of("/images/side.jpg", "/images/detail.jpg"), loaded.getGalleryImages());
        loaded.getGalleryImages().clear();
        products.saveAndFlush(loaded);
        em.clear();
        assertEquals(List.of(), products.findById(id).orElseThrow().getGalleryImages());
    }
}
