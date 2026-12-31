package com.example.demo.controller;

import com.example.demo.model.Order;
import com.example.demo.model.OrderStatus;
import com.example.demo.model.Payment;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.PaymentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminOrderControllerTest {

    private Order orderWithStatus(Long id, OrderStatus status) {
        Order order = new Order();
        order.setId(id);
        order.setStatus(status);
        return order;
    }

    @Test
    void noCrossOriginAnnotationPresent() {
        assertFalse(AdminOrderController.class.isAnnotationPresent(CrossOrigin.class));
    }

    @Test
    void updateOrderStatusAllowsValidTransitionAndSetsTimestamp() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        AdminOrderController controller = new AdminOrderController(orderRepo, paymentRepo, mock(com.example.demo.service.InventoryService.class));

        Order order = orderWithStatus(1L, OrderStatus.CONFIRMED);
        when(orderRepo.findById(1L)).thenReturn(Optional.of(order));
        when(orderRepo.findByIdForUpdate(1L)).thenReturn(Optional.of(order));
        when(orderRepo.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        Order updated = controller.updateOrderStatus(1L, OrderStatus.QUALITY_CHECK);

        assertEquals(OrderStatus.QUALITY_CHECK, updated.getStatus());
        assertNotNull(updated.getQualityCheckedAt());
        verify(orderRepo).save(order);
    }

    @Test
    void updateOrderStatusSameStatusIsIdempotentNoOp() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        AdminOrderController controller = new AdminOrderController(orderRepo, paymentRepo, mock(com.example.demo.service.InventoryService.class));

        Order order = orderWithStatus(2L, OrderStatus.CONFIRMED);
        when(orderRepo.findById(2L)).thenReturn(Optional.of(order));
        when(orderRepo.findByIdForUpdate(2L)).thenReturn(Optional.of(order));

        Order updated = controller.updateOrderStatus(2L, OrderStatus.CONFIRMED);

        assertSame(order, updated);
        verify(orderRepo, never()).save(any());
    }

    @Test
    void updateOrderStatusSupportsReturnAndRefundTransitions() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        AdminOrderController controller = new AdminOrderController(orderRepo, paymentRepo, mock(com.example.demo.service.InventoryService.class));

        Order order = orderWithStatus(3L, OrderStatus.SHIPPED);
        when(orderRepo.findById(3L)).thenReturn(Optional.of(order));
        when(orderRepo.findByIdForUpdate(3L)).thenReturn(Optional.of(order));
        when(orderRepo.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        assertEquals(OrderStatus.OUT_FOR_DELIVERY,
                controller.updateOrderStatus(3L, OrderStatus.OUT_FOR_DELIVERY).getStatus());
        assertEquals(OrderStatus.DELIVERED,
                controller.updateOrderStatus(3L, OrderStatus.DELIVERED).getStatus());
        assertEquals(OrderStatus.RETURN_REQUESTED,
                controller.updateOrderStatus(3L, OrderStatus.RETURN_REQUESTED).getStatus());
        assertEquals(OrderStatus.DELIVERED,
                controller.updateOrderStatus(3L, OrderStatus.DELIVERED).getStatus());
        assertEquals(OrderStatus.RETURN_REQUESTED,
                controller.updateOrderStatus(3L, OrderStatus.RETURN_REQUESTED).getStatus());
        assertEquals(OrderStatus.RETURNED,
                controller.updateOrderStatus(3L, OrderStatus.RETURNED).getStatus());
        assertEquals(OrderStatus.REFUNDED,
                controller.updateOrderStatus(3L, OrderStatus.REFUNDED).getStatus());
    }

    @Test
    void updateOrderStatusRejectsInvalidTransitionsWithConflict() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        AdminOrderController controller = new AdminOrderController(orderRepo, paymentRepo, mock(com.example.demo.service.InventoryService.class));

        Order pending = orderWithStatus(10L, OrderStatus.PENDING);
        when(orderRepo.findById(10L)).thenReturn(Optional.of(pending));
        when(orderRepo.findByIdForUpdate(10L)).thenReturn(Optional.of(pending));
        ResponseStatusException pendingToDelivered = assertThrows(ResponseStatusException.class,
                () -> controller.updateOrderStatus(10L, OrderStatus.DELIVERED));
        assertEquals(HttpStatus.CONFLICT, pendingToDelivered.getStatusCode());
        assertEquals("Invalid order status transition", pendingToDelivered.getReason());

        Order cancelled = orderWithStatus(11L, OrderStatus.CANCELLED);
        when(orderRepo.findById(11L)).thenReturn(Optional.of(cancelled));
        when(orderRepo.findByIdForUpdate(11L)).thenReturn(Optional.of(cancelled));
        ResponseStatusException cancelledToConfirmed = assertThrows(ResponseStatusException.class,
                () -> controller.updateOrderStatus(11L, OrderStatus.CONFIRMED));
        assertEquals(HttpStatus.CONFLICT, cancelledToConfirmed.getStatusCode());

        Order refunded = orderWithStatus(12L, OrderStatus.REFUNDED);
        when(orderRepo.findById(12L)).thenReturn(Optional.of(refunded));
        when(orderRepo.findByIdForUpdate(12L)).thenReturn(Optional.of(refunded));
        ResponseStatusException refundedToPending = assertThrows(ResponseStatusException.class,
                () -> controller.updateOrderStatus(12L, OrderStatus.PENDING));
        assertEquals(HttpStatus.CONFLICT, refundedToPending.getStatusCode());

        Order unknown = orderWithStatus(13L, null);
        when(orderRepo.findById(13L)).thenReturn(Optional.of(unknown));
        when(orderRepo.findByIdForUpdate(13L)).thenReturn(Optional.of(unknown));
        ResponseStatusException nullToConfirmed = assertThrows(ResponseStatusException.class,
                () -> controller.updateOrderStatus(13L, OrderStatus.CONFIRMED));
        assertEquals(HttpStatus.CONFLICT, nullToConfirmed.getStatusCode());

        verify(orderRepo, never()).save(any());
    }

    @Test
    void updateOrderStatusRejectsInvalidIdAndNullStatus() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        AdminOrderController controller = new AdminOrderController(orderRepo, paymentRepo, mock(com.example.demo.service.InventoryService.class));

        ResponseStatusException badId = assertThrows(ResponseStatusException.class,
                () -> controller.updateOrderStatus(0L, OrderStatus.CONFIRMED));
        assertEquals(HttpStatus.BAD_REQUEST, badId.getStatusCode());

        ResponseStatusException nullStatus = assertThrows(ResponseStatusException.class,
                () -> controller.updateOrderStatus(1L, null));
        assertEquals(HttpStatus.BAD_REQUEST, nullStatus.getStatusCode());
    }

    @Test
    void deleteOrderAllowsPendingAndCancelledWithoutPayments() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        AdminOrderController controller = new AdminOrderController(orderRepo, paymentRepo, mock(com.example.demo.service.InventoryService.class));

        Order pending = orderWithStatus(20L, OrderStatus.PENDING);
        when(orderRepo.findById(20L)).thenReturn(Optional.of(pending));
        when(orderRepo.findByIdForUpdate(20L)).thenReturn(Optional.of(pending));
        when(paymentRepo.findAllByOrderId(20L)).thenReturn(List.of());
        assertEquals("Order deleted successfully", controller.deleteOrder(20L));
        verify(orderRepo).delete(pending);

        Order cancelled = orderWithStatus(21L, OrderStatus.CANCELLED);
        when(orderRepo.findById(21L)).thenReturn(Optional.of(cancelled));
        when(orderRepo.findByIdForUpdate(21L)).thenReturn(Optional.of(cancelled));
        when(paymentRepo.findAllByOrderId(21L)).thenReturn(List.of());
        assertEquals("Order deleted successfully", controller.deleteOrder(21L));
        verify(orderRepo).delete(cancelled);
    }

    @Test
    void deleteOrderRejectsNonPendingNonCancelledOrderWithConflict() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        AdminOrderController controller = new AdminOrderController(orderRepo, paymentRepo, mock(com.example.demo.service.InventoryService.class));

        Order confirmed = orderWithStatus(30L, OrderStatus.CONFIRMED);
        when(orderRepo.findById(30L)).thenReturn(Optional.of(confirmed));
        when(orderRepo.findByIdForUpdate(30L)).thenReturn(Optional.of(confirmed));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.deleteOrder(30L));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(orderRepo, never()).delete(any());
    }

    @Test
    void deleteOrderRejectsOrderWithPaymentRecordsWithConflict() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        AdminOrderController controller = new AdminOrderController(orderRepo, paymentRepo, mock(com.example.demo.service.InventoryService.class));

        Order pending = orderWithStatus(40L, OrderStatus.PENDING);
        when(orderRepo.findById(40L)).thenReturn(Optional.of(pending));
        when(orderRepo.findByIdForUpdate(40L)).thenReturn(Optional.of(pending));
        when(paymentRepo.findAllByOrderId(40L)).thenReturn(List.of(new Payment()));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.deleteOrder(40L));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(orderRepo, never()).delete(any());
    }
}
