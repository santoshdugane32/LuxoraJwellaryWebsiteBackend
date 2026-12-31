package com.example.demo.service;

import com.example.demo.dto.VerifyPaymentRequest;
import com.example.demo.model.Order;
import com.example.demo.model.OrderStatus;
import com.example.demo.model.Payment;
import com.example.demo.model.PaymentStatus;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.PaymentRepository;
import com.razorpay.OrderClient;
import com.razorpay.PaymentClient;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.razorpay.Utils;
import jakarta.persistence.EntityManager;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Constructor;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentServiceTest {

    private static final String TEST_KEY_ID = "rzp_test_unit_key_123";
    private static final String TEST_SECRET = "test_rzp_secret_for_unit_tests_only";
    private static final String BUYER_EMAIL = "buyer@example.com";
    private static final String RZP_ORDER_ID = "order_test_123";
    private static final String RZP_PAYMENT_ID = "pay_test_456";

    private RazorpayClient razorpayClient;
    private OrderClient orderClient;
    private PaymentClient paymentClient;
    private PaymentRepository paymentRepo;
    private OrderRepository orderRepo;
    private PaymentService service;

    @BeforeEach
    void setUp() {
        razorpayClient = mock(RazorpayClient.class);
        orderClient = mock(OrderClient.class);
        paymentClient = mock(PaymentClient.class);
        razorpayClient.orders = orderClient;
        razorpayClient.payments = paymentClient;

        paymentRepo = mock(PaymentRepository.class);
        orderRepo = mock(OrderRepository.class);
        when(orderRepo.findByIdForUpdate(any(Long.class))).thenAnswer(inv -> orderRepo.findById(inv.getArgument(0)));
        service = new PaymentService(razorpayClient, paymentRepo, orderRepo);
        ReflectionTestUtils.setField(service, "inventoryService", org.mockito.Mockito.mock(InventoryService.class));
        ReflectionTestUtils.setField(service, "razorpayKeyId", TEST_KEY_ID);
        ReflectionTestUtils.setField(service, "razorpaySecret", TEST_SECRET);
    }

    private String validSignature(String orderId, String paymentId) throws RazorpayException {
        return Utils.getHash(orderId + "|" + paymentId, TEST_SECRET);
    }

    private Order pendingOrder(Long id, String email, double totalInr) {
        Order order = new Order();
        order.setId(id);
        order.setUserEmail(email);
        order.setTotalAmount(totalInr);
        order.setStatus(OrderStatus.PENDING);
        return order;
    }

    private Payment createdPayment(Long orderId, String rzpOrderId, Long amountInr) {
        Payment payment = new Payment();
        payment.setId(1L);
        payment.setOrderId(orderId);
        payment.setRazorpayOrderId(rzpOrderId);
        payment.setAmount(amountInr);
        payment.setCurrency("INR");
        payment.setStatus(PaymentStatus.CREATED);
        return payment;
    }

    private VerifyPaymentRequest verifyReq(Long orderId, String rzpOrderId, String rzpPaymentId, String sig) {
        return new VerifyPaymentRequest(orderId, rzpOrderId, rzpPaymentId, sig);
    }

    private com.razorpay.Payment razorpayPaymentEntity(JSONObject json) throws Exception {
        Constructor<com.razorpay.Payment> ctor = com.razorpay.Payment.class.getDeclaredConstructor(JSONObject.class);
        ctor.setAccessible(true);
        return ctor.newInstance(json);
    }

    private com.razorpay.Order razorpayOrderEntity(JSONObject json) throws Exception {
        Constructor<com.razorpay.Order> ctor = com.razorpay.Order.class.getDeclaredConstructor(JSONObject.class);
        ctor.setAccessible(true);
        return ctor.newInstance(json);
    }

    @Test
    void verifyPaymentSucceedsWithValidSignatureCapturedAmountAndMarksOrderConfirmed() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("id", RZP_PAYMENT_ID)
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000L)));

        boolean result = service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL);

        assertTrue(result);
        assertEquals(PaymentStatus.SUCCESS, stored.getStatus());
        assertEquals(RZP_PAYMENT_ID, stored.getRazorpayPaymentId());
        assertEquals(sig, stored.getRazorpaySignature());
        assertNotNull(stored.getPaymentTime());
        assertEquals(OrderStatus.CONFIRMED, order.getStatus());
        assertNotNull(order.getConfirmedAt());
        verify(paymentRepo).save(stored);
        verify(orderRepo).save(order);
    }

    @Test
    void verifyPaymentRejectsInvalidSignatureWithoutCallingRazorpayOrSaving() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, "bad_signature"), BUYER_EMAIL));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(paymentClient, never()).fetch(any());
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void verifyPaymentRejectsMismatchedRequestOrderId() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(999L, RZP_ORDER_ID, RZP_PAYMENT_ID, "sig"), BUYER_EMAIL));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(paymentClient, never()).fetch(any());
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void verifyPaymentRejectsWrongOwner() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, "other@example.com", 5000.0);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, "sig"), BUYER_EMAIL));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(paymentClient, never()).fetch(any());
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void verifyPaymentRejectsAmountMismatchAndCurrencyMismatch() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        // Amount mismatch (499900 vs 500000)
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 499900L)));
        ResponseStatusException amtEx = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        assertEquals(HttpStatus.BAD_REQUEST, amtEx.getStatusCode());

        // Currency mismatch (USD vs INR)
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "USD")
                .put("amount", 500000L)));
        ResponseStatusException curEx = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        assertEquals(HttpStatus.BAD_REQUEST, curEx.getStatusCode());
    }

    @Test
    void verifyPaymentRejectsFractionalAmountFromRazorpay() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000.75)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void verifyPaymentRejectsNullStoredAmountWithBadRequestNotNpe() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, null);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000L)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void verifyPaymentRejectsNullStoredOrderIdWithConflictNotServerError() {
        Payment stored = createdPayment(null, RZP_ORDER_ID, 5000L);
        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(null, RZP_ORDER_ID, RZP_PAYMENT_ID, "sig"), BUYER_EMAIL));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    @Test
    void verifyPaymentRejectsBlankGatewaySecretAsServiceUnavailable() {
        ReflectionTestUtils.setField(service, "razorpaySecret", "");
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, "sig"), BUYER_EMAIL));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
    }

    @Test
    void verifyPaymentRejectsNullRazorpayPaymentResponseAsBadGateway() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(null);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
    }

    @Test
    void verifyPaymentIsIdempotentForSamePaymentIdAndRejectsDifferentPaymentId() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        stored.setStatus(PaymentStatus.SUCCESS);
        stored.setRazorpayPaymentId(RZP_PAYMENT_ID);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        order.setStatus(OrderStatus.CONFIRMED);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        assertTrue(service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, "any"), BUYER_EMAIL));
        verify(paymentClient, never()).fetch(any());
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, "pay_other_999", "any"), BUYER_EMAIL));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    @Test
    void verifyPaymentPropagatesRazorpayApiFailure() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenThrow(new RazorpayException("timeout"));

        assertThrows(RazorpayException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void verifyPaymentPropagatesPersistenceFailure() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000L)));
        doThrow(new RuntimeException("db write failed")).when(orderRepo).save(order);

        assertThrows(RuntimeException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
    }

    @Test
    void verifyPaymentRejectsMissingIdsAndAuthorizedOnlyStatus() throws Exception {
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, "", RZP_PAYMENT_ID, "sig"), BUYER_EMAIL)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, "  ", "sig"), BUYER_EMAIL)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, null), BUYER_EMAIL)).getStatusCode());

        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);
        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("order_id", RZP_ORDER_ID)
                .put("status", "authorized")
                .put("currency", "INR")
                .put("amount", 500000L)));

        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL)).getStatusCode());
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void createOrderRejectsNullRazorpayOrderResponseAsBadGateway() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.empty());
        when(orderClient.create(any(JSONObject.class))).thenReturn(null);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.createOrder(100L, BUYER_EMAIL));
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
    }

    @Test
    void createOrderRejectsNullReusedRazorpayOrderAsBadGateway() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        Payment existing = createdPayment(100L, RZP_ORDER_ID, 5000L);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.of(existing));
        when(orderClient.fetch(RZP_ORDER_ID)).thenReturn(null);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.createOrder(100L, BUYER_EMAIL));
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
    }

    @Test
    void createOrderReusesActiveCreatedOrderAndRejectsOrderMissingId() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        Payment existing = createdPayment(100L, RZP_ORDER_ID, 5000L);
        com.razorpay.Order active = razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID)
                .put("status", "created")
                .put("amount", 500000L)
                .put("currency", "INR")
                .put("receipt", "ORDER_100"));

        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.of(existing));
        when(orderClient.fetch(RZP_ORDER_ID)).thenReturn(active);
        assertEquals(RZP_ORDER_ID, service.createOrder(100L, BUYER_EMAIL).get("id"));

        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.empty());
        when(orderClient.create(any(JSONObject.class))).thenReturn(razorpayOrderEntity(new JSONObject().put("status", "created")));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.createOrder(100L, BUYER_EMAIL));
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
    }

    @Test
    void createOrderRejectsMissingKeyIdOrSecretWithoutCallingRazorpay() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.empty());

        ReflectionTestUtils.setField(service, "razorpayKeyId", "  ");
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, () -> service.createOrder(100L, BUYER_EMAIL)).getStatusCode());

        ReflectionTestUtils.setField(service, "razorpayKeyId", TEST_KEY_ID);
        ReflectionTestUtils.setField(service, "razorpaySecret", "");
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, () -> service.createOrder(100L, BUYER_EMAIL)).getStatusCode());

        verify(orderClient, never()).create(any());
        verify(orderClient, never()).fetch(any());
    }

    @Test
    void createOrderCreatesNewOrderWithPaiseReceiptAndSavesPayment() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.empty());
        when(orderClient.create(any(JSONObject.class))).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID)
                .put("amount", 500000L)
                .put("currency", "INR")
                .put("receipt", "ORDER_100")
                .put("status", "created")));

        com.razorpay.Order created = service.createOrder(100L, BUYER_EMAIL);
        assertEquals(RZP_ORDER_ID, created.get("id"));

        ArgumentCaptor<JSONObject> reqCaptor = ArgumentCaptor.forClass(JSONObject.class);
        verify(orderClient).create(reqCaptor.capture());
        assertEquals(500000L, reqCaptor.getValue().getLong("amount"));
        assertEquals("INR", reqCaptor.getValue().getString("currency"));
        assertEquals("ORDER_100", reqCaptor.getValue().getString("receipt"));

        ArgumentCaptor<Payment> paymentCaptor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepo).save(paymentCaptor.capture());
        Payment saved = paymentCaptor.getValue();
        assertEquals(100L, saved.getOrderId());
        assertEquals(RZP_ORDER_ID, saved.getRazorpayOrderId());
        assertEquals(5000L, saved.getAmount());
        assertEquals("INR", saved.getCurrency());
        assertEquals(PaymentStatus.CREATED, saved.getStatus());
    }

    @Test
    void createOrderRejectsJsonNullAndWrongTypeProviderFields() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.empty());

        when(orderClient.create(any(JSONObject.class))).thenReturn(
                razorpayOrderEntity(new JSONObject().put("id", JSONObject.NULL)));
        assertEquals(HttpStatus.BAD_GATEWAY,
                assertThrows(ResponseStatusException.class, () -> service.createOrder(100L, BUYER_EMAIL)).getStatusCode());

        when(orderClient.create(any(JSONObject.class))).thenReturn(
                razorpayOrderEntity(new JSONObject().put("id", 12345)));
        assertEquals(HttpStatus.BAD_GATEWAY,
                assertThrows(ResponseStatusException.class, () -> service.createOrder(100L, BUYER_EMAIL)).getStatusCode());

        Payment existing = createdPayment(100L, RZP_ORDER_ID, 5000L);
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.of(existing));
        when(orderClient.fetch(RZP_ORDER_ID)).thenReturn(
                razorpayOrderEntity(new JSONObject().put("status", JSONObject.NULL)));
        assertEquals(HttpStatus.BAD_GATEWAY,
                assertThrows(ResponseStatusException.class, () -> service.createOrder(100L, BUYER_EMAIL)).getStatusCode());
    }

    @Test
    void createOrderRejectsReusedOrderWithMismatchedIdAmountCurrencyReceiptOrStoredAmount() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        // Stored payment amount mismatch
        Payment wrongStoredAmt = createdPayment(100L, RZP_ORDER_ID, 4999L);
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.of(wrongStoredAmt));
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> service.createOrder(100L, BUYER_EMAIL)).getStatusCode());

        Payment existing = createdPayment(100L, RZP_ORDER_ID, 5000L);
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.of(existing));

        // Wrong fetched ID
        when(orderClient.fetch(RZP_ORDER_ID)).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", "order_other")
                .put("status", "created")
                .put("amount", 500000L)
                .put("currency", "INR")
                .put("receipt", "ORDER_100")));
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> service.createOrder(100L, BUYER_EMAIL)).getStatusCode());

        // Wrong fetched amount
        when(orderClient.fetch(RZP_ORDER_ID)).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID)
                .put("status", "created")
                .put("amount", 499900L)
                .put("currency", "INR")
                .put("receipt", "ORDER_100")));
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> service.createOrder(100L, BUYER_EMAIL)).getStatusCode());

        // Wrong fetched currency
        when(orderClient.fetch(RZP_ORDER_ID)).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID)
                .put("status", "created")
                .put("amount", 500000L)
                .put("currency", "USD")
                .put("receipt", "ORDER_100")));
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> service.createOrder(100L, BUYER_EMAIL)).getStatusCode());

        // Wrong fetched receipt
        when(orderClient.fetch(RZP_ORDER_ID)).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID)
                .put("status", "created")
                .put("amount", 500000L)
                .put("currency", "INR")
                .put("receipt", "ORDER_999")));
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> service.createOrder(100L, BUYER_EMAIL)).getStatusCode());
    }

    @Test
    void createOrderBlocksRefundedPaymentAndAllowsFailedRetry() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        Payment refunded = createdPayment(100L, RZP_ORDER_ID, 5000L);
        refunded.setStatus(PaymentStatus.REFUNDED);
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.of(refunded));
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> service.createOrder(100L, BUYER_EMAIL)).getStatusCode());
        verify(orderClient, never()).create(any());
        verify(paymentRepo, never()).save(any());

        Payment failed = createdPayment(100L, "order_old", 5000L);
        failed.setStatus(PaymentStatus.FAILED);
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.of(failed));
        when(orderClient.create(any(JSONObject.class))).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID)
                .put("status", "created")
                .put("amount", 500000L)
                .put("currency", "INR")
                .put("receipt", "ORDER_100")));
        service.createOrder(100L, BUYER_EMAIL);
        assertEquals(PaymentStatus.CREATED, failed.getStatus());
        assertEquals(RZP_ORDER_ID, failed.getRazorpayOrderId());
        verify(paymentRepo).save(failed);
    }

    @Test
    void verifyPaymentTrimsInputsRejectsWrongOrderIdNonNumericAmountAndOrderTotalMismatch() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        stored.setCurrency(" inr ");
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        // Wrong provider order_id
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("order_id", "order_different")
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000L)));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, " " + RZP_ORDER_ID + " ", " " + RZP_PAYMENT_ID + " ", " " + sig + " "), BUYER_EMAIL)).getStatusCode());

        // Non-numeric / missing amount
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", "500000")));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL)).getStatusCode());

        // Order total mismatch vs stored payment amount
        Order changedOrder = pendingOrder(100L, BUYER_EMAIL, 6000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(changedOrder));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000L)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL)).getStatusCode());

        // Valid trimmed happy path with normalized stored currency
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        assertTrue(service.verifyPayment(
                verifyReq(100L, " " + RZP_ORDER_ID + " ", " " + RZP_PAYMENT_ID + " ", " " + sig + " "),
                " " + BUYER_EMAIL + " "));
        assertEquals(RZP_PAYMENT_ID, stored.getRazorpayPaymentId());
        assertEquals(sig, stored.getRazorpaySignature());
    }

    @Test
    void verifyPaymentRejectsNonCreatedPaymentAndNonPendingOrderAndJsonNull() throws Exception {
        Payment failed = createdPayment(100L, RZP_ORDER_ID, 5000L);
        failed.setStatus(PaymentStatus.FAILED);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(failed));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, "sig"), BUYER_EMAIL)).getStatusCode());

        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);
        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("order_id", JSONObject.NULL)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000L)));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL)).getStatusCode());

        order.setStatus(OrderStatus.CANCELLED);
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000L)));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL)).getStatusCode());
    }

    @Test
    void verifyPaymentRejectsFailedStatusWithClearMessageWithoutSaving() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("id", RZP_PAYMENT_ID)
                .put("order_id", RZP_ORDER_ID)
                .put("status", "failed")
                .put("currency", "INR")
                .put("amount", 500000L)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Payment failed. Please try again.", ex.getReason());
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void verifyPaymentRejectsPendingCreatedStatusWithClearMessageWithoutSaving() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("id", RZP_PAYMENT_ID)
                .put("order_id", RZP_ORDER_ID)
                .put("status", "created")
                .put("currency", "INR")
                .put("amount", 500000L)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Payment has not been captured successfully", ex.getReason());
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void verifyPaymentAuthorizedStatusReturnsExactMessage() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("id", RZP_PAYMENT_ID)
                .put("order_id", RZP_ORDER_ID)
                .put("status", "authorized")
                .put("currency", "INR")
                .put("amount", 500000L)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Payment is authorized but not captured yet", ex.getReason());
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void createOrderRejectsAttemptedReusedOrderWithoutOverwritingPayment() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        Payment existing = createdPayment(100L, RZP_ORDER_ID, 5000L);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.of(existing));
        when(orderClient.fetch(RZP_ORDER_ID)).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID)
                .put("status", "attempted")
                .put("amount", 500000L)
                .put("currency", "INR")
                .put("receipt", "ORDER_100")));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.createOrder(100L, BUYER_EMAIL));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("The previous payment attempt is no longer active. Please contact support.", ex.getReason());
        verify(orderClient, never()).create(any());
        verify(paymentRepo, never()).save(any());
    }

    @Test
    void createOrderRejectsPaidReusedOrderWithoutOverwritingPayment() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        Payment existing = createdPayment(100L, RZP_ORDER_ID, 5000L);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.of(existing));
        when(orderClient.fetch(RZP_ORDER_ID)).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID)
                .put("status", "paid")
                .put("amount", 500000L)
                .put("currency", "INR")
                .put("receipt", "ORDER_100")));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.createOrder(100L, BUYER_EMAIL));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Payment may already be completed. Please check your order status.", ex.getReason());
        verify(orderClient, never()).create(any());
        verify(paymentRepo, never()).save(any());
    }

    @Test
    void createOrderRejectsNonPendingOrderStatusesWithoutCallingRazorpay() throws Exception {
        for (OrderStatus status : new OrderStatus[]{OrderStatus.CONFIRMED, OrderStatus.CANCELLED}) {
            Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
            order.setStatus(status);
            when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                    service.createOrder(100L, BUYER_EMAIL));

            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            assertEquals("This order is not awaiting payment", ex.getReason());
        }

        verify(orderClient, never()).create(any());
        verify(orderClient, never()).fetch(any());
        verify(paymentRepo, never()).save(any());
    }

    @Test
    void verifyPaymentRejectsConfirmedOrderWhenPaymentStillCreatedWithoutSaving() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        order.setStatus(OrderStatus.CONFIRMED);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("id", RZP_PAYMENT_ID)
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000L)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Order is no longer awaiting payment", ex.getReason());
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void createOrderRejectsNewlyCreatedOrderWithMismatchedAmountCurrencyOrReceiptWithoutSaving() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.empty());

        JSONObject[] badOrders = new JSONObject[]{
                new JSONObject().put("id", RZP_ORDER_ID).put("amount", 499900L).put("currency", "INR").put("receipt", "ORDER_100"),
                new JSONObject().put("id", RZP_ORDER_ID).put("amount", 500000L).put("currency", "USD").put("receipt", "ORDER_100"),
                new JSONObject().put("id", RZP_ORDER_ID).put("amount", 500000L).put("currency", "INR").put("receipt", "ORDER_999"),
                new JSONObject().put("id", RZP_ORDER_ID).put("amount", JSONObject.NULL).put("currency", "INR").put("receipt", "ORDER_100")
        };

        for (JSONObject bad : badOrders) {
            when(orderClient.create(any(JSONObject.class))).thenReturn(razorpayOrderEntity(bad));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                    service.createOrder(100L, BUYER_EMAIL));
            assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
        }

        verify(paymentRepo, never()).save(any());
    }

    @Test
    void createOrderTrimsUserEmailForOwnershipCheck() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.empty());
        when(orderClient.create(any(JSONObject.class))).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID)
                .put("amount", 500000L)
                .put("currency", "INR")
                .put("receipt", "ORDER_100")
                .put("status", "created")));

        com.razorpay.Order created = service.createOrder(100L, " " + BUYER_EMAIL + " ");
        assertEquals(RZP_ORDER_ID, created.get("id"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.createOrder(100L, " other@example.com "));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        assertEquals("You are not authorized to access this order", ex.getReason());

        verify(orderClient).create(any(JSONObject.class));
        verify(paymentRepo).save(any(Payment.class));
    }

    @Test
    void verifyPaymentRejectsRefundedStoredPaymentWithoutCallingRazorpayOrSaving() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        stored.setStatus(PaymentStatus.REFUNDED);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, "sig"), BUYER_EMAIL));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("This payment cannot be verified", ex.getReason());
        verify(paymentClient, never()).fetch(any());
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void createOrderRejectsInvalidStoredPaymentCurrencyWithoutCallingRazorpayOrSaving() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        Payment existing = createdPayment(100L, RZP_ORDER_ID, 5000L);
        existing.setCurrency("USD");

        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.of(existing));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.createOrder(100L, BUYER_EMAIL));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Stored payment currency is invalid", ex.getReason());
        verify(orderClient, never()).fetch(any());
        verify(orderClient, never()).create(any());
        verify(paymentRepo, never()).save(any());
    }

    @Test
    void createOrderRejectsNullZeroNegativeFractionalAndNonFiniteOrderTotalWithoutCallingRazorpay() throws Exception {
        Double[] invalidTotals = new Double[]{
                null,
                0.0,
                -100.0,
                5000.50,
                Double.NaN,
                Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY
        };

        for (Double total : invalidTotals) {
            Order order = new Order();
            order.setId(100L);
            order.setUserEmail(BUYER_EMAIL);
            order.setTotalAmount(total);
            order.setStatus(OrderStatus.PENDING);
            when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                    service.createOrder(100L, BUYER_EMAIL));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }

        verify(orderClient, never()).create(any());
        verify(orderClient, never()).fetch(any());
        verify(paymentRepo, never()).save(any());
    }

    @Test
    void verifyPaymentRejectsLowercaseAndInvalidCurrencyWithoutSaving() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        Object[] invalidCurrencies = new Object[]{"usd", "eur", "  ", JSONObject.NULL};
        for (Object currency : invalidCurrencies) {
            when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                    .put("id", RZP_PAYMENT_ID)
                    .put("order_id", RZP_ORDER_ID)
                    .put("status", "captured")
                    .put("currency", currency)
                    .put("amount", 500000L)));

            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                    service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }

        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void verifyPaymentRejectsMissingAndMalformedRequiredProviderFieldsWithoutSaving() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));

        JSONObject[] badPayloads = new JSONObject[]{
                new JSONObject()
                        .put("id", RZP_PAYMENT_ID)
                        .put("order_id", RZP_ORDER_ID)
                        .put("currency", "INR")
                        .put("amount", 500000L),
                new JSONObject()
                        .put("id", RZP_PAYMENT_ID)
                        .put("order_id", RZP_ORDER_ID)
                        .put("status", "   ")
                        .put("currency", "INR")
                        .put("amount", 500000L),
                new JSONObject()
                        .put("id", RZP_PAYMENT_ID)
                        .put("order_id", RZP_ORDER_ID)
                        .put("status", JSONObject.NULL)
                        .put("currency", "INR")
                        .put("amount", 500000L),
                new JSONObject()
                        .put("id", RZP_PAYMENT_ID)
                        .put("status", "captured")
                        .put("currency", "INR")
                        .put("amount", 500000L),
                new JSONObject()
                        .put("id", RZP_PAYMENT_ID)
                        .put("order_id", RZP_ORDER_ID)
                        .put("status", "captured")
                        .put("currency", "INR"),
                new JSONObject()
                        .put("id", RZP_PAYMENT_ID)
                        .put("order_id", RZP_ORDER_ID)
                        .put("status", "captured")
                        .put("currency", "INR")
                        .put("amount", JSONObject.NULL),
                new JSONObject()
                        .put("id", RZP_PAYMENT_ID)
                        .put("order_id", RZP_ORDER_ID)
                        .put("status", "captured")
                        .put("currency", "INR")
                        .put("amount", "500000")
        };

        for (JSONObject payload : badPayloads) {
            when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(payload));

            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                    service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }

        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    private static class TxRecorder implements PlatformTransactionManager {
        final AtomicInteger activeDepth = new AtomicInteger(0);
        final AtomicInteger readTxCount = new AtomicInteger(0);
        final AtomicInteger writeTxCount = new AtomicInteger(0);
        final AtomicInteger readCommitCount = new AtomicInteger(0);
        final AtomicInteger readRollbackCount = new AtomicInteger(0);
        final AtomicInteger writeCommitCount = new AtomicInteger(0);
        final AtomicInteger writeRollbackCount = new AtomicInteger(0);

        private static class TaggedStatus extends SimpleTransactionStatus {
            final boolean readOnly;
            TaggedStatus(boolean readOnly) { this.readOnly = readOnly; }
        }

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            boolean readOnly = definition != null && definition.isReadOnly();
            activeDepth.incrementAndGet();
            if (readOnly) readTxCount.incrementAndGet(); else writeTxCount.incrementAndGet();
            return new TaggedStatus(readOnly);
        }

        @Override
        public void commit(TransactionStatus status) {
            activeDepth.decrementAndGet();
            if (((TaggedStatus) status).readOnly) readCommitCount.incrementAndGet(); else writeCommitCount.incrementAndGet();
        }

        @Override
        public void rollback(TransactionStatus status) {
            activeDepth.decrementAndGet();
            if (((TaggedStatus) status).readOnly) readRollbackCount.incrementAndGet(); else writeRollbackCount.incrementAndGet();
        }
    }

    private PaymentService newTxService(TxRecorder tx, EntityManager em) {
        PaymentService txService = new PaymentService(razorpayClient, paymentRepo, orderRepo, tx);
        ReflectionTestUtils.setField(txService, "inventoryService", org.mockito.Mockito.mock(InventoryService.class));
        ReflectionTestUtils.setField(txService, "razorpayKeyId", TEST_KEY_ID);
        ReflectionTestUtils.setField(txService, "razorpaySecret", TEST_SECRET);
        if (em != null) {
            ReflectionTestUtils.setField(txService, "entityManager", em);
        }
        return txService;
    }

    @Test
    void createOrderHandlesDataIntegrityViolationAsConflict() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.empty());
        when(orderClient.create(any(JSONObject.class))).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID)
                .put("amount", 500000L)
                .put("currency", "INR")
                .put("receipt", "ORDER_100")
                .put("status", "created")));
        doThrow(new DataIntegrityViolationException("ux_payments_order_id"))
                .when(paymentRepo).flush();

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.createOrder(100L, BUYER_EMAIL));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("A concurrent payment order request is already in progress. Please retry.", ex.getReason());
    }

    @Test
    void createOrderRejectsWhenAnotherRequestCreatedActivePaymentDuringGatewayCall() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        Payment winner = createdPayment(100L, "order_winner_999", 5000L);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));
        when(orderClient.create(any(JSONObject.class))).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID)
                .put("amount", 500000L)
                .put("currency", "INR")
                .put("receipt", "ORDER_100")
                .put("status", "created")));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.createOrder(100L, BUYER_EMAIL));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("A concurrent payment order request is already in progress. Please retry.", ex.getReason());
        verify(paymentRepo, never()).save(any());
        verify(paymentRepo, never()).flush();
    }

    @Test
    void verifyPaymentHandlesConcurrentSamePaymentRaceIdempotently() throws Exception {
        Payment initial = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Payment committedSame = createdPayment(100L, RZP_ORDER_ID, 5000L);
        committedSame.setStatus(PaymentStatus.SUCCESS);
        committedSame.setRazorpayPaymentId(RZP_PAYMENT_ID);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID))
                .thenReturn(Optional.of(initial))
                .thenReturn(Optional.of(committedSame));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("id", RZP_PAYMENT_ID)
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000L)));

        assertTrue(service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void verifyPaymentRejectsConcurrentDifferentPaymentRaceWithConflict() throws Exception {
        Payment initial = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Payment committedOther = createdPayment(100L, RZP_ORDER_ID, 5000L);
        committedOther.setStatus(PaymentStatus.SUCCESS);
        committedOther.setRazorpayPaymentId("pay_winner_999");
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID))
                .thenReturn(Optional.of(initial))
                .thenReturn(Optional.of(committedOther));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("id", RZP_PAYMENT_ID)
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000L)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("A different payment has already been recorded", ex.getReason());
        verify(paymentRepo, never()).save(any());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void verifyPaymentHandlesCrossOrderDuplicatePaymentIdConstraintViolationAsConflict() throws Exception {
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("id", RZP_PAYMENT_ID)
                .put("order_id", RZP_ORDER_ID)
                .put("status", "captured")
                .put("currency", "INR")
                .put("amount", 500000L)));
        doThrow(new DataIntegrityViolationException("unique_razorpay_payment_id"))
                .when(paymentRepo).flush();

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("Payment could not be recorded due to a conflicting update. Please check your order status.", ex.getReason());
    }

    @Test
    void createOrderAndVerifyPaymentExecuteRazorpayCallsOutsideTransactions() throws Exception {
        TxRecorder tx = new TxRecorder();
        EntityManager em = mock(EntityManager.class);
        PaymentService txService = newTxService(tx, em);

        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.empty());

        AtomicBoolean createCalledOutsideTx = new AtomicBoolean(false);
        when(orderClient.create(any(JSONObject.class))).thenAnswer(inv -> {
            createCalledOutsideTx.set(tx.activeDepth.get() == 0 && tx.readTxCount.get() == 1 && tx.writeTxCount.get() == 0);
            return razorpayOrderEntity(new JSONObject()
                    .put("id", RZP_ORDER_ID)
                    .put("amount", 500000L)
                    .put("currency", "INR")
                    .put("receipt", "ORDER_100")
                    .put("status", "created"));
        });

        txService.createOrder(100L, BUYER_EMAIL);
        assertTrue(createCalledOutsideTx.get());
        assertEquals(1, tx.readTxCount.get());
        assertEquals(1, tx.readCommitCount.get());
        assertEquals(1, tx.writeTxCount.get());
        assertEquals(1, tx.writeCommitCount.get());
        assertEquals(0, tx.writeRollbackCount.get());
        assertEquals(0, tx.activeDepth.get());

        InOrder createOrderOrder = inOrder(em, orderRepo);
        createOrderOrder.verify(em).clear();
        createOrderOrder.verify(orderRepo).findByIdForUpdate(100L);

        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);
        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));

        AtomicBoolean fetchCalledOutsideTx = new AtomicBoolean(false);
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenAnswer(inv -> {
            fetchCalledOutsideTx.set(tx.activeDepth.get() == 0 && tx.readTxCount.get() == 2 && tx.writeTxCount.get() == 1);
            return razorpayPaymentEntity(new JSONObject()
                    .put("id", RZP_PAYMENT_ID)
                    .put("order_id", RZP_ORDER_ID)
                    .put("status", "captured")
                    .put("currency", "INR")
                    .put("amount", 500000L));
        });

        assertTrue(txService.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        assertTrue(fetchCalledOutsideTx.get());
        assertEquals(2, tx.readTxCount.get());
        assertEquals(2, tx.readCommitCount.get());
        assertEquals(2, tx.writeTxCount.get());
        assertEquals(2, tx.writeCommitCount.get());
        assertEquals(0, tx.writeRollbackCount.get());
        assertEquals(0, tx.activeDepth.get());
    }

    @Test
    void createOrderReuseFetchExecutesOutsideTxWithZeroWriteTx() throws Exception {
        TxRecorder tx = new TxRecorder();
        PaymentService txService = newTxService(tx, mock(EntityManager.class));

        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        Payment existing = createdPayment(100L, RZP_ORDER_ID, 5000L);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.of(existing));

        AtomicBoolean fetchOutsideTx = new AtomicBoolean(false);
        when(orderClient.fetch(RZP_ORDER_ID)).thenAnswer(inv -> {
            fetchOutsideTx.set(tx.activeDepth.get() == 0 && tx.readTxCount.get() == 1 && tx.writeTxCount.get() == 0);
            return razorpayOrderEntity(new JSONObject()
                    .put("id", RZP_ORDER_ID)
                    .put("status", "created")
                    .put("amount", 500000L)
                    .put("currency", "INR")
                    .put("receipt", "ORDER_100"));
        });

        assertEquals(RZP_ORDER_ID, txService.createOrder(100L, BUYER_EMAIL).get("id"));
        assertTrue(fetchOutsideTx.get());
        assertEquals(1, tx.readCommitCount.get());
        assertEquals(0, tx.writeTxCount.get());
        assertEquals(0, tx.activeDepth.get());
        verify(paymentRepo, never()).save(any());
        verify(paymentRepo, never()).flush();
    }

    @Test
    void createOrderRollsBackWriteTxWhenOrderTotalChangesOrSaveHitsConstraint() throws Exception {
        TxRecorder tx1 = new TxRecorder();
        PaymentService txService1 = newTxService(tx1, mock(EntityManager.class));
        Order initial = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        Order changed = pendingOrder(100L, BUYER_EMAIL, 6000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(initial));
        doReturn(Optional.of(changed)).when(orderRepo).findByIdForUpdate(100L);
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.empty());
        when(orderClient.create(any(JSONObject.class))).thenReturn(razorpayOrderEntity(new JSONObject()
                .put("id", RZP_ORDER_ID).put("amount", 500000L).put("currency", "INR").put("receipt", "ORDER_100").put("status", "created")));

        ResponseStatusException totalEx = assertThrows(ResponseStatusException.class, () ->
                txService1.createOrder(100L, BUYER_EMAIL));
        assertEquals(HttpStatus.CONFLICT, totalEx.getStatusCode());
        assertEquals("Order total changed while creating payment order. Please retry.", totalEx.getReason());
        assertEquals(1, tx1.readCommitCount.get());
        assertEquals(1, tx1.writeRollbackCount.get());
        assertEquals(0, tx1.writeCommitCount.get());
        assertEquals(0, tx1.activeDepth.get());
        verify(paymentRepo, never()).save(any());

        TxRecorder tx2 = new TxRecorder();
        PaymentService txService2 = newTxService(tx2, mock(EntityManager.class));
        doReturn(Optional.of(initial)).when(orderRepo).findByIdForUpdate(100L);
        doThrow(new DataIntegrityViolationException("ux_payments_order_id")).when(paymentRepo).save(any(Payment.class));

        ResponseStatusException dupEx = assertThrows(ResponseStatusException.class, () ->
                txService2.createOrder(100L, BUYER_EMAIL));
        assertEquals(HttpStatus.CONFLICT, dupEx.getStatusCode());
        assertEquals(1, tx2.writeRollbackCount.get());
        assertEquals(0, tx2.writeCommitCount.get());
        assertEquals(0, tx2.activeDepth.get());
        verify(paymentRepo, never()).flush();
    }

    @Test
    void verifyPaymentRollsBackWriteTxOnConcurrentOrderCancelOrConstraintViolation() throws Exception {
        TxRecorder tx1 = new TxRecorder();
        PaymentService txService1 = newTxService(tx1, mock(EntityManager.class));
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order pending = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        Order cancelled = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        cancelled.setStatus(OrderStatus.CANCELLED);
        String sig = validSignature(RZP_ORDER_ID, RZP_PAYMENT_ID);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(pending));
        doReturn(Optional.of(cancelled)).when(orderRepo).findByIdForUpdate(100L);
        when(paymentClient.fetch(RZP_PAYMENT_ID)).thenReturn(razorpayPaymentEntity(new JSONObject()
                .put("id", RZP_PAYMENT_ID).put("order_id", RZP_ORDER_ID).put("status", "captured").put("currency", "INR").put("amount", 500000L)));

        ResponseStatusException cancelEx = assertThrows(ResponseStatusException.class, () ->
                txService1.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        assertEquals(HttpStatus.CONFLICT, cancelEx.getStatusCode());
        assertEquals("Order is no longer awaiting payment", cancelEx.getReason());
        assertEquals(1, tx1.readCommitCount.get());
        assertEquals(1, tx1.writeRollbackCount.get());
        assertEquals(0, tx1.writeCommitCount.get());
        assertEquals(0, tx1.activeDepth.get());
        verify(paymentRepo, never()).save(any());

        TxRecorder tx2 = new TxRecorder();
        PaymentService txService2 = newTxService(tx2, mock(EntityManager.class));
        doReturn(Optional.of(pending)).when(orderRepo).findByIdForUpdate(100L);
        doThrow(new DataIntegrityViolationException("unique_razorpay_payment_id")).when(paymentRepo).flush();

        ResponseStatusException divEx = assertThrows(ResponseStatusException.class, () ->
                txService2.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, sig), BUYER_EMAIL));
        assertEquals(HttpStatus.CONFLICT, divEx.getStatusCode());
        assertEquals("Payment could not be recorded due to a conflicting update. Please check your order status.", divEx.getReason());
        assertEquals(1, tx2.writeRollbackCount.get());
        assertEquals(0, tx2.writeCommitCount.get());
        assertEquals(0, tx2.activeDepth.get());
    }

    @Test
    void verifyPaymentInvalidSignatureAndReplayNeverOpenWriteTx() throws Exception {
        TxRecorder tx = new TxRecorder();
        PaymentService txService = newTxService(tx, mock(EntityManager.class));
        Payment stored = createdPayment(100L, RZP_ORDER_ID, 5000L);
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);

        when(paymentRepo.findByRazorpayOrderId(RZP_ORDER_ID)).thenReturn(Optional.of(stored));
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () ->
                txService.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, "bad"), BUYER_EMAIL)).getStatusCode());
        assertEquals(1, tx.readCommitCount.get());
        assertEquals(0, tx.writeTxCount.get());

        stored.setStatus(PaymentStatus.SUCCESS);
        stored.setRazorpayPaymentId(RZP_PAYMENT_ID);
        assertTrue(txService.verifyPayment(verifyReq(100L, RZP_ORDER_ID, RZP_PAYMENT_ID, "any"), BUYER_EMAIL));
        assertEquals(2, tx.readCommitCount.get());
        assertEquals(0, tx.writeTxCount.get());
        assertEquals(0, tx.activeDepth.get());
    }

    @Test
    void createOrderPropagatesRazorpayExceptionWithoutSaving() throws Exception {
        Order order = pendingOrder(100L, BUYER_EMAIL, 5000.0);
        when(orderRepo.findById(100L)).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrderId(100L)).thenReturn(Optional.empty());
        when(orderClient.create(any(JSONObject.class))).thenThrow(new RazorpayException("gateway timeout"));

        assertThrows(RazorpayException.class, () -> service.createOrder(100L, BUYER_EMAIL));
        verify(paymentRepo, never()).save(any());
        verify(paymentRepo, never()).flush();
    }
}
