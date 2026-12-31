package com.example.demo.controller;

import com.example.demo.model.Order;
import com.example.demo.model.OrderStatus;
import com.example.demo.model.Payment;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.PaymentRepository;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/admin/orders")
@PreAuthorize("hasRole('ADMIN')")
public class AdminOrderController {

    public record TrackingUpdate(String shippingCarrier, String trackingNumber) {}

    @PutMapping("/{id}/tracking")
    @Transactional
    public Order updateTracking(@PathVariable Long id, @RequestBody TrackingUpdate update) {
        if (update == null || update.shippingCarrier() == null || update.trackingNumber() == null
                || update.shippingCarrier().isBlank() || update.trackingNumber().isBlank()
                || update.shippingCarrier().length() > 100 || update.trackingNumber().length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a carrier and tracking number (up to 100 characters)");
        }
        Order order = repository.findByIdForUpdate(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
        order.setShippingCarrier(update.shippingCarrier().trim());
        order.setTrackingNumber(update.trackingNumber().trim());
        return repository.save(order);
    }

    private static final Map<OrderStatus, Set<OrderStatus>> VALID_TRANSITIONS = Map.ofEntries(
            Map.entry(OrderStatus.PENDING, Set.of(OrderStatus.CONFIRMED, OrderStatus.CANCELLED)),
            Map.entry(OrderStatus.CONFIRMED, Set.of(OrderStatus.QUALITY_CHECK, OrderStatus.CANCELLED)),
            Map.entry(OrderStatus.QUALITY_CHECK, Set.of(OrderStatus.PACKED, OrderStatus.CANCELLED)),
            Map.entry(OrderStatus.PACKED, Set.of(OrderStatus.SHIPPED, OrderStatus.CANCELLED)),
            Map.entry(OrderStatus.SHIPPED, Set.of(OrderStatus.OUT_FOR_DELIVERY, OrderStatus.DELIVERED)),
            Map.entry(OrderStatus.OUT_FOR_DELIVERY, Set.of(OrderStatus.DELIVERED, OrderStatus.CANCELLED)),
            Map.entry(OrderStatus.DELIVERED, Set.of(OrderStatus.RETURN_REQUESTED)),
            Map.entry(OrderStatus.RETURN_REQUESTED, Set.of(OrderStatus.RETURNED, OrderStatus.DELIVERED)),
            Map.entry(OrderStatus.RETURNED, Set.of(OrderStatus.REFUNDED)),
            Map.entry(OrderStatus.CANCELLED, Set.of()),
            Map.entry(OrderStatus.REFUNDED, Set.of())
    );

    private final OrderRepository repository;
    private final PaymentRepository paymentRepository;
    private final com.example.demo.service.InventoryService inventoryService;

    // Constructor injection
    public AdminOrderController(OrderRepository repository, PaymentRepository paymentRepository,
            com.example.demo.service.InventoryService inventoryService) {
        this.repository = repository;
        this.paymentRepository = paymentRepository;
        this.inventoryService = inventoryService;
    }

    // GET ALL ORDERS
    @GetMapping
    public List<Order> getAllOrders() {
        return repository.findAll();
    }

    @GetMapping("/page")
    public org.springframework.data.domain.Page<Order> getOrdersPage(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination");
        }
        return repository.findAll(org.springframework.data.domain.PageRequest.of(page, size,
                org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "id")));
    }

    public record OrderStats(long totalOrders, double revenue) {}

    @GetMapping("/stats")
    public OrderStats stats() {
        Double revenue = repository.sumTotalsForStatuses(Set.of(OrderStatus.CONFIRMED,
                OrderStatus.QUALITY_CHECK, OrderStatus.PACKED, OrderStatus.SHIPPED,
                OrderStatus.OUT_FOR_DELIVERY, OrderStatus.DELIVERED));
        return new OrderStats(repository.count(), revenue == null ? 0 : revenue);
    }

    // UPDATE ORDER STATUS
    @PutMapping("/{id}/{status}")
    @Transactional
    public Order updateOrderStatus(
            @PathVariable Long id,
            @PathVariable OrderStatus status) {

        if (id == null || id <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid order ID"
            );
        }

        if (status == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid order status"
            );
        }

        Order order = repository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Order not found"
                ));

        OrderStatus currentStatus = order.getStatus();
        if (currentStatus == status) {
            return order;
        }

        if (currentStatus == null
                || !VALID_TRANSITIONS.getOrDefault(currentStatus, Set.of()).contains(status)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Invalid order status transition"
            );
        }

        if (currentStatus == OrderStatus.PENDING && status == OrderStatus.CONFIRMED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Payment must be confirmed through checkout");
        }
        if (status == OrderStatus.CANCELLED) {
            inventoryService.restore(order);
        }
        order.setStatus(status);

        LocalDateTime now = LocalDateTime.now();

        switch (status) {
            case PENDING -> {
                // No timestamp update
            }

            case CONFIRMED -> {
                if (order.getConfirmedAt() == null) {
                    order.setConfirmedAt(now);
                }
            }

            case QUALITY_CHECK -> {
                if (order.getQualityCheckedAt() == null) {
                    order.setQualityCheckedAt(now);
                }
            }

            case PACKED -> {
                if (order.getPackedAt() == null) {
                    order.setPackedAt(now);
                }
            }

            case SHIPPED -> {
                if (order.getShippedAt() == null) {
                    order.setShippedAt(now);
                }
            }

            case OUT_FOR_DELIVERY -> {
                if (order.getOutForDeliveryAt() == null) {
                    order.setOutForDeliveryAt(now);
                }
            }

            case DELIVERED -> {
                if (order.getDeliveredAt() == null) {
                    order.setDeliveredAt(now);
                }
            }

            case CANCELLED -> {
                if (order.getCancelledAt() == null) {
                    order.setCancelledAt(now);
                }
            }

            case RETURN_REQUESTED -> {
                if (order.getReturnRequestedAt() == null) {
                    order.setReturnRequestedAt(now);
                }
            }

            case RETURNED -> {
                if (order.getReturnedAt() == null) {
                    order.setReturnedAt(now);
                }
            }

            case REFUNDED -> {
                if (order.getRefundedAt() == null) {
                    order.setRefundedAt(now);
                }
            }
        }

        return repository.save(order);
    }

    // GET ORDER BY ID
    @GetMapping("/{id}")
    public Order getOrder(@PathVariable Long id) {
        if (id == null || id <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid order ID"
            );
        }

        return repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Order not found"
                ));
    }

    // DELETE ORDER
    @DeleteMapping("/{id}")
    @Transactional
    public String deleteOrder(@PathVariable Long id) {
        if (id == null || id <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid order ID"
            );
        }

        Order order = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Order not found"
                ));

        if (order.getStatus() != OrderStatus.PENDING
                && order.getStatus() != OrderStatus.CANCELLED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Only pending or cancelled orders can be deleted"
            );
        }

        List<Payment> payments = paymentRepository.findAllByOrderId(id);
        if (payments != null && !payments.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Cannot delete an order with payment records"
            );
        }

        inventoryService.restore(order);
        repository.delete(order);

        return "Order deleted successfully";
    }
}
