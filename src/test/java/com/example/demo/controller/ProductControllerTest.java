package com.example.demo.controller;

import com.example.demo.model.Product;
import com.example.demo.repository.ProductRepository;
import com.example.demo.service.ProductService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductControllerTest {

    @Test
    void exploreCategoryUsesRepositoryQueryInsteadOfFindAll() {
        ProductRepository repo = mock(ProductRepository.class);
        ProductService service = mock(ProductService.class);
        ProductController controller = new ProductController(repo, service);

        Product p = new Product(1L, "Gold Ring", "Gold", null, 3, 22, 5.0, 10.0);
        when(service.getProductsByCategory("Gold")).thenReturn(List.of(p));

        List<Product> result = controller.explore("Gold", null);

        assertEquals(1, result.size());
        verify(service).getProductsByCategory("Gold");
        verify(repo, never()).findAll();
    }

    @Test
    void addProductDelegatesToProductService() {
        ProductRepository repo = mock(ProductRepository.class);
        ProductService service = mock(ProductService.class);
        ProductController controller = new ProductController(repo, service);

        Product req = new Product(99L, "Chain", "Gold", null, 2, 22, 8.0, 12.0);
        when(service.addProduct(req)).thenReturn(req);

        controller.addProduct(req);

        verify(service).addProduct(req);
        verify(repo, never()).save(req);
    }
}
