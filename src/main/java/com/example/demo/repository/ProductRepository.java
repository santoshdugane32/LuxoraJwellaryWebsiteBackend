package com.example.demo.repository;

import com.example.demo.model.Product;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;

public interface ProductRepository extends JpaRepository<Product, Long> {

    Page<Product> findByNameContainingIgnoreCaseOrCategoryContainingIgnoreCase(String name, String category, Pageable pageable);

    Page<Product> findByNameContainingIgnoreCase(String name, Pageable pageable);
    Page<Product> findByCategoryIgnoreCase(String category, Pageable pageable);
    Page<Product> findByCategoryIgnoreCaseAndNameContainingIgnoreCase(String category, String name, Pageable pageable);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.id = :id")
    java.util.Optional<Product> findByIdForUpdate(@Param("id") Long id);

    // Search products by name
    @Query("""
            SELECT p FROM Product p
            WHERE LOWER(p.name)
            LIKE LOWER(CONCAT('%', :keyword, '%'))
            """)
    List<Product> searchByName(@Param("keyword") String keyword);

    // Search products by category and name
    @Query("""
            SELECT p FROM Product p
            WHERE LOWER(p.category) = LOWER(:category)
            AND LOWER(p.name)
            LIKE LOWER(CONCAT('%', :keyword, '%'))
            """)
    List<Product> searchByCategoryAndName(
            @Param("category") String category,
            @Param("keyword") String keyword
    );

    // Find products by category
    List<Product> findByCategoryIgnoreCase(String category);

    // Search products by partial name
    List<Product> findByNameContainingIgnoreCase(String name);

    @Query("""
            SELECT DISTINCT p.category FROM Product p
            WHERE p.category IS NOT NULL AND TRIM(p.category) <> ''
            ORDER BY p.category
            """)
    List<String> findDistinctCategories();
}
