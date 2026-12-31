package com.example.demo.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.example.demo.dto.CreateOrderRequest;
import com.example.demo.dto.VerifyPaymentRequest;
import com.example.demo.service.PaymentService;
import com.razorpay.Order;
import com.razorpay.RazorpayException;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Constructor;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class PaymentControllerTest {

    private Authentication auth() {
        return new UsernamePasswordAuthenticationToken("buyer@example.com", null, List.of());
    }

    private Order razorpayOrder(JSONObject json) throws Exception {
        Constructor<Order> ctor = Order.class.getDeclaredConstructor(JSONObject.class);
        ctor.setAccessible(true);
        return ctor.newInstance(json);
    }

    @Test
    void createOrderReturnsRazorpayJsonMapAndRejectsMissingOrNonPositiveOrderIdOrAuth() throws Exception {
        PaymentService service = mock(PaymentService.class);
        PaymentController controller = new PaymentController(service);

        assertEquals(HttpStatus.UNAUTHORIZED,
                controller.createOrder(new CreateOrderRequest(1L, null), null).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                controller.createOrder(new CreateOrderRequest(null, null), auth()).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                controller.createOrder(new CreateOrderRequest(0L, null), auth()).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                controller.createOrder(new CreateOrderRequest(-5L, null), auth()).getStatusCode());

        Order rzpOrder = razorpayOrder(new JSONObject()
                .put("id", "order_test_1")
                .put("amount", 500000)
                .put("currency", "INR")
                .put("status", "created"));
        when(service.createOrder(1L, "buyer@example.com")).thenReturn(rzpOrder);

        ResponseEntity<?> response = controller.createOrder(new CreateOrderRequest(1L, 1), auth());
        assertEquals(HttpStatus.OK, response.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) response.getBody();
        assertEquals("order_test_1", body.get("id"));
        assertEquals(500000, body.get("amount"));
        assertEquals("INR", body.get("currency"));

        when(service.createOrder(2L, "buyer@example.com")).thenThrow(new RazorpayException("upstream timeout"));
        ResponseEntity<?> err502 = controller.createOrder(new CreateOrderRequest(2L, null), auth());
        assertEquals(HttpStatus.BAD_GATEWAY, err502.getStatusCode());
        assertEquals(false, ((Map<?, ?>) err502.getBody()).get("success"));
        assertEquals("Unable to reach payment gateway", ((Map<?, ?>) err502.getBody()).get("message"));
    }

    @Test
    void verifyPaymentMapsSuccessTrimmingMissingDetailsGatewayAndServiceErrors() throws Exception {
        PaymentService service = mock(PaymentService.class);
        PaymentController controller = new PaymentController(service);

        assertEquals(HttpStatus.UNAUTHORIZED,
                controller.verifyPayment(new VerifyPaymentRequest(1L, "o", "p", "s"), null).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                controller.verifyPayment(new VerifyPaymentRequest(1L, "", "p", "s"), auth()).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                controller.verifyPayment(new VerifyPaymentRequest(0L, "o", "p", "s"), auth()).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                controller.verifyPayment(new VerifyPaymentRequest(-1L, "o", "p", "s"), auth()).getStatusCode());

        VerifyPaymentRequest paddedReq = new VerifyPaymentRequest(1L, " order_1 ", " pay_1 ", " sig_1 ");
        when(service.verifyPayment(any(VerifyPaymentRequest.class), eq("buyer@example.com"))).thenReturn(true);
        ResponseEntity<?> ok = controller.verifyPayment(paddedReq, auth());
        assertEquals(HttpStatus.OK, ok.getStatusCode());
        assertTrue(((Map<?, ?>) ok.getBody()).get("success").equals(true));

        ArgumentCaptor<VerifyPaymentRequest> reqCaptor = ArgumentCaptor.forClass(VerifyPaymentRequest.class);
        verify(service).verifyPayment(reqCaptor.capture(), eq("buyer@example.com"));
        assertEquals("order_1", reqCaptor.getValue().getRazorpayOrderId());
        assertEquals("pay_1", reqCaptor.getValue().getRazorpayPaymentId());
        assertEquals("sig_1", reqCaptor.getValue().getRazorpaySignature());

        VerifyPaymentRequest badCfgReq = new VerifyPaymentRequest(2L, "order_2", "pay_2", "sig_2");
        when(service.verifyPayment(any(VerifyPaymentRequest.class), eq("buyer@example.com")))
                .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Payment gateway is not configured"));
        ResponseEntity<?> err503 = controller.verifyPayment(badCfgReq, auth());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, err503.getStatusCode());
        assertFalse((Boolean) ((Map<?, ?>) err503.getBody()).get("success"));

        VerifyPaymentRequest gatewayReq = new VerifyPaymentRequest(3L, "order_3", "pay_3", "sig_3");
        when(service.verifyPayment(any(VerifyPaymentRequest.class), eq("buyer@example.com")))
                .thenThrow(new RazorpayException("sensitive upstream body"));
        ResponseEntity<?> err502 = controller.verifyPayment(gatewayReq, auth());
        assertEquals(HttpStatus.BAD_GATEWAY, err502.getStatusCode());
        assertEquals("Unable to verify payment with gateway", ((Map<?, ?>) err502.getBody()).get("message"));

        VerifyPaymentRequest boomReq = new VerifyPaymentRequest(4L, "order_4", "pay_4", "sig_4");
        when(service.verifyPayment(any(VerifyPaymentRequest.class), eq("buyer@example.com")))
                .thenThrow(new RuntimeException("secret internal details"));
        ResponseEntity<?> err500 = controller.verifyPayment(boomReq, auth());
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, err500.getStatusCode());
        assertEquals("Unable to verify payment", ((Map<?, ?>) err500.getBody()).get("message"));
    }

    @Test
    void verifyPaymentReturnsClearConflictMessagesForFailedAuthorizedAndPending() throws Exception {
        PaymentService service = mock(PaymentService.class);
        PaymentController controller = new PaymentController(service);

        List<String> expectedMessages = List.of(
                "Payment failed. Please try again.",
                "Payment is authorized but not captured yet",
                "Payment has not been captured successfully"
        );

        for (int i = 0; i < expectedMessages.size(); i++) {
            String expectedMessage = expectedMessages.get(i);
            long orderId = 10L + i;
            VerifyPaymentRequest req = new VerifyPaymentRequest(
                    orderId,
                    "order_" + orderId,
                    "pay_" + orderId,
                    "sig_" + orderId
            );

            when(service.verifyPayment(any(VerifyPaymentRequest.class), eq("buyer@example.com")))
                    .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, expectedMessage));

            ResponseEntity<?> response = controller.verifyPayment(req, auth());
            assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
            @SuppressWarnings("unchecked")
            Map<String, Object> body = (Map<String, Object>) response.getBody();
            assertEquals(false, body.get("success"));
            assertEquals(expectedMessage, body.get("message"));
        }
    }

    @Test
    void createOrderIgnoresTamperedAmountAndNeverExposesSecrets() throws Exception {
        PaymentService service = mock(PaymentService.class);
        PaymentController controller = new PaymentController(service);

        Order rzpOrder = razorpayOrder(new JSONObject()
                .put("id", "order_test_safe")
                .put("amount", 500000)
                .put("currency", "INR")
                .put("status", "created"));
        when(service.createOrder(1L, "buyer@example.com")).thenReturn(rzpOrder);

        ResponseEntity<?> response = controller.createOrder(new CreateOrderRequest(1L, 1), auth());
        assertEquals(HttpStatus.OK, response.getStatusCode());

        verify(service).createOrder(1L, "buyer@example.com");
        verifyNoMoreInteractions(service);

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) response.getBody();
        assertEquals("order_test_safe", body.get("id"));
        assertEquals(500000, body.get("amount"));
        assertEquals("INR", body.get("currency"));
        assertFalse(body.containsKey("razorpaySecret"));
        assertFalse(body.containsKey("secret"));
        assertFalse(body.containsKey("key_secret"));
        assertFalse(body.containsKey("razorpayKeySecret"));
    }

    @Test
    void verifyPaymentLogsStructuredReasonCodesWithoutSensitiveIdentifiers() throws Exception {
        PaymentService service = mock(PaymentService.class);
        PaymentController controller = new PaymentController(service);

        Logger controllerLogger = (Logger) LoggerFactory.getLogger(PaymentController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        controllerLogger.addAppender(appender);

        String fakeOrderId = "order_sensitive_999";
        String fakePaymentId = "pay_sensitive_888";
        String fakeSignature = "sig_sensitive_777";
        String fakeEmail = "sensitive-buyer@example.com";
        Authentication sensitiveAuth = new UsernamePasswordAuthenticationToken(fakeEmail, null, List.of());

        record RejectionCase(HttpStatus status, String reason, String expectedReasonCode) {}

        List<RejectionCase> cases = List.of(
                new RejectionCase(HttpStatus.CONFLICT, "Payment failed. Please try again.", "PAYMENT_FAILED"),
                new RejectionCase(HttpStatus.CONFLICT, "Payment is authorized but not captured yet", "AUTHORIZED_NOT_CAPTURED"),
                new RejectionCase(HttpStatus.CONFLICT, "Payment has not been captured successfully", "NOT_CAPTURED"),
                new RejectionCase(HttpStatus.SERVICE_UNAVAILABLE, "Payment gateway is not configured", "GATEWAY_NOT_CONFIGURED")
        );

        try {
            for (int i = 0; i < cases.size(); i++) {
                RejectionCase tc = cases.get(i);
                when(service.verifyPayment(any(VerifyPaymentRequest.class), eq(fakeEmail)))
                        .thenThrow(new ResponseStatusException(tc.status(), tc.reason()));

                VerifyPaymentRequest req = new VerifyPaymentRequest(
                        100L + i,
                        fakeOrderId,
                        fakePaymentId,
                        fakeSignature
                );

                ResponseEntity<?> response = controller.verifyPayment(req, sensitiveAuth);
                assertEquals(tc.status(), response.getStatusCode());
            }

            assertEquals(cases.size(), appender.list.size());
            for (int i = 0; i < cases.size(); i++) {
                RejectionCase tc = cases.get(i);
                ILoggingEvent event = appender.list.get(i);
                String message = event.getFormattedMessage();

                assertEquals(Level.WARN, event.getLevel());
                assertTrue(message.contains("reasonCode=" + tc.expectedReasonCode()),
                        "Expected reasonCode=" + tc.expectedReasonCode() + " in: " + message);
                assertFalse(message.contains(fakeOrderId), "Log must not contain razorpayOrderId");
                assertFalse(message.contains(fakePaymentId), "Log must not contain razorpayPaymentId");
                assertFalse(message.contains(fakeSignature), "Log must not contain razorpaySignature");
                assertFalse(message.contains(fakeEmail), "Log must not contain user email");
            }
        } finally {
            controllerLogger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void logsStructuredReasonCodesForInvalidPaymentCurrencyAndInvalidAmount() throws Exception {
        PaymentService service = mock(PaymentService.class);
        PaymentController controller = new PaymentController(service);

        Logger controllerLogger = (Logger) LoggerFactory.getLogger(PaymentController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        controllerLogger.addAppender(appender);

        String fakeOrderId = "order_sensitive_999";
        String fakePaymentId = "pay_sensitive_888";
        String fakeSignature = "sig_sensitive_777";
        String fakeEmail = "sensitive-buyer@example.com";
        Authentication sensitiveAuth = new UsernamePasswordAuthenticationToken(fakeEmail, null, List.of());

        try {
            when(service.createOrder(201L, fakeEmail))
                    .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Stored payment currency is invalid"));
            ResponseEntity<?> currencyResp = controller.createOrder(new CreateOrderRequest(201L, null), sensitiveAuth);
            assertEquals(HttpStatus.CONFLICT, currencyResp.getStatusCode());
            assertEquals(false, ((Map<?, ?>) currencyResp.getBody()).get("success"));
            assertEquals("Stored payment currency is invalid", ((Map<?, ?>) currencyResp.getBody()).get("message"));

            when(service.verifyPayment(any(VerifyPaymentRequest.class), eq(fakeEmail)))
                    .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid order amount"));
            ResponseEntity<?> amountResp = controller.verifyPayment(
                    new VerifyPaymentRequest(202L, fakeOrderId, fakePaymentId, fakeSignature),
                    sensitiveAuth
            );
            assertEquals(HttpStatus.BAD_REQUEST, amountResp.getStatusCode());
            assertEquals(false, ((Map<?, ?>) amountResp.getBody()).get("success"));
            assertEquals("Invalid order amount", ((Map<?, ?>) amountResp.getBody()).get("message"));

            assertEquals(2, appender.list.size());

            ILoggingEvent currencyEvent = appender.list.get(0);
            String currencyLog = currencyEvent.getFormattedMessage();
            assertEquals(Level.WARN, currencyEvent.getLevel());
            assertTrue(currencyLog.contains("reasonCode=INVALID_PAYMENT_CURRENCY"),
                    "Expected reasonCode=INVALID_PAYMENT_CURRENCY in: " + currencyLog);
            assertFalse(currencyLog.contains(fakeEmail), "Log must not contain user email");

            ILoggingEvent amountEvent = appender.list.get(1);
            String amountLog = amountEvent.getFormattedMessage();
            assertEquals(Level.WARN, amountEvent.getLevel());
            assertTrue(amountLog.contains("reasonCode=INVALID_AMOUNT"),
                    "Expected reasonCode=INVALID_AMOUNT in: " + amountLog);
            assertFalse(amountLog.contains(fakeOrderId), "Log must not contain razorpayOrderId");
            assertFalse(amountLog.contains(fakePaymentId), "Log must not contain razorpayPaymentId");
            assertFalse(amountLog.contains(fakeSignature), "Log must not contain razorpaySignature");
            assertFalse(amountLog.contains(fakeEmail), "Log must not contain user email");
        } finally {
            controllerLogger.detachAppender(appender);
            appender.stop();
        }
    }
}
