
package com.example.demo.repository;

import com.example.demo.model.Order;
import com.example.demo.model.OrderStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    Optional<Order> findByIdAndUserEmail(Long id, String email);

    @Query("SELECT COUNT(o) FROM Order o JOIN o.items i WHERE o.userEmail = :email AND i.productId = :productId AND o.status = :status")
    long countPurchasedProduct(@Param("email") String email, @Param("productId") Long productId,
                               @Param("status") OrderStatus status);

    @Query("SELECT SUM(o.totalAmount) FROM Order o WHERE o.status IN :statuses")
    Double sumTotalsForStatuses(@Param("statuses") java.util.Collection<OrderStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") Long id);

    // USER ORDERS
    List<Order> findByUserEmail(String email);

    Page<Order> findByUserEmail(String email, Pageable pageable);

    Page<Order> findByUserEmailAndStatus(
            String email,
            OrderStatus status,
            Pageable pageable
    );

    // SEARCH BY ORDER ID OR PRODUCT NAME
    @Query("""
        SELECT DISTINCT o FROM Order o
        JOIN o.items i
        WHERE o.userEmail = :email
        AND (
            CAST(o.id AS string) LIKE CONCAT('%', :search, '%')
            OR LOWER(i.productName) LIKE LOWER(CONCAT('%', :search, '%'))
        )
        """)
    Page<Order> searchByUserAndKeyword(
            @Param("email") String email,
            @Param("search") String search,
            Pageable pageable
    );

    // SEARCH BY ORDER ID OR PRODUCT NAME + STATUS
    @Query("""
        SELECT DISTINCT o FROM Order o
        JOIN o.items i
        WHERE o.userEmail = :email
        AND o.status = :status
        AND (
            CAST(o.id AS string) LIKE CONCAT('%', :search, '%')
            OR LOWER(i.productName) LIKE LOWER(CONCAT('%', :search, '%'))
        )
        """)
    Page<Order> searchByUserStatusAndKeyword(
            @Param("email") String email,
            @Param("status") OrderStatus status,
            @Param("search") String search,
            Pageable pageable
    );
}
