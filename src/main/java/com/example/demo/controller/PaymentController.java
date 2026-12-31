
package com.example.demo.controller;

import com.example.demo.dto.CreateOrderRequest;
import com.example.demo.dto.VerifyPaymentRequest;
import com.example.demo.service.PaymentService;
import com.razorpay.Order;
import com.razorpay.RazorpayException;

import jakarta.validation.Valid;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/payment")
public class PaymentController {

    private static final Logger logger =
            LoggerFactory.getLogger(PaymentController.class);

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    private boolean isAuthenticated(Authentication auth) {
        return auth != null
                && auth.isAuthenticated()
                && !(auth instanceof AnonymousAuthenticationToken);
    }

    private String classifyRejectionReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "UNSPECIFIED";
        }
        return switch (reason.trim()) {
            case "This order is already paid" -> "ALREADY_PAID";
            case "This payment has already been refunded" -> "PAYMENT_REFUNDED";
            case "Payment is authorized but not captured yet" -> "AUTHORIZED_NOT_CAPTURED";
            case "Payment failed. Please try again." -> "PAYMENT_FAILED";
            case "Payment has not been captured successfully" -> "NOT_CAPTURED";
            case "This order is not awaiting payment",
                 "Order is no longer awaiting payment" -> "ORDER_NOT_AWAITING_PAYMENT";
            case "Payment signature verification failed" -> "SIGNATURE_FAILED";
            case "Payment gateway is not configured" -> "GATEWAY_NOT_CONFIGURED";
            case "You are not authorized to access this order" -> "OWNERSHIP_DENIED";
            case "A different payment has already been recorded" -> "DIFFERENT_PAYMENT_RECORDED";
            case "Payment may already be completed. Please check your order status." -> "PAYMENT_MAY_BE_COMPLETED";
            case "The previous payment attempt is no longer active. Please contact support." -> "PREVIOUS_ATTEMPT_INACTIVE";
            case "Order not found" -> "ORDER_NOT_FOUND";
            case "Payment record not found" -> "PAYMENT_RECORD_NOT_FOUND";
            case "Payment details do not match the order",
                 "Payment does not belong to the specified order",
                 "Existing Razorpay order does not match this order",
                 "Stored payment does not match this order",
                 "Stored payment amount does not match the order total" -> "ORDER_PAYMENT_MISMATCH";
            case "Stored payment currency is invalid" -> "INVALID_PAYMENT_CURRENCY";
            case "Stored payment is missing an associated order" -> "PAYMENT_MISSING_ORDER";
            case "Invalid order amount",
                 "Invalid stored payment amount",
                 "Order total must be a whole number of rupees" -> "INVALID_AMOUNT";
            case "A concurrent payment order request is already in progress. Please retry.",
                 "Payment could not be recorded due to a conflicting update. Please check your order status." -> "CONCURRENT_PAYMENT_CONFLICT";
            case "Order total changed while creating payment order. Please retry." -> "ORDER_TOTAL_CHANGED";
            default -> "OTHER";
        };
    }

    // CREATE RAZORPAY ORDER
    @PostMapping("/create-order")
    public ResponseEntity<?> createOrder(
            @Valid @RequestBody CreateOrderRequest request,
            Authentication auth
    ) {
        if (!isAuthenticated(auth)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of(
                            "success", false,
                            "message", "Authentication required"
                    ));
        }

        if (request == null || request.getOrderId() == null) {
            return ResponseEntity.badRequest()
                    .body(Map.of(
                            "success", false,
                            "message", "Order ID is required"
                    ));
        }

        if (request.getOrderId() <= 0) {
            return ResponseEntity.badRequest()
                    .body(Map.of(
                            "success", false,
                            "message", "Order ID must be positive"
                    ));
        }

        try {
            // The backend reads the saved order amount.
            // Never trust an amount submitted by React.
            Order razorpayOrder = paymentService.createOrder(
                    request.getOrderId(),
                    auth.getName()
            );

            // Preserve the response structure expected by Checkout.jsx.
            return ResponseEntity.ok(razorpayOrder.toJson().toMap());

        } catch (ResponseStatusException ex) {
            logger.warn(
                    "Razorpay order request rejected: status={}, reasonCode={}",
                    ex.getStatusCode(),
                    classifyRejectionReason(ex.getReason())
            );

            return ResponseEntity.status(ex.getStatusCode())
                    .body(Map.of(
                            "success", false,
                            "message", ex.getReason() != null
                                    ? ex.getReason()
                                    : "Payment order request rejected"
                    ));

        } catch (RazorpayException ex) {
            logger.error("Razorpay gateway error during order creation: {}", ex.getClass().getSimpleName());

            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of(
                            "success", false,
                            "message", "Unable to reach payment gateway"
                    ));

        } catch (Exception ex) {
            logger.error("Failed to create Razorpay order: {}", ex.getClass().getSimpleName());

            return ResponseEntity.status(
                    HttpStatus.INTERNAL_SERVER_ERROR
            ).body(Map.of(
                    "success", false,
                    "message", "Unable to create payment order"
            ));
        }
    }

    // VERIFY RAZORPAY PAYMENT
    @PostMapping("/verify")
    public ResponseEntity<?> verifyPayment(
            @Valid @RequestBody VerifyPaymentRequest request,
            Authentication auth
    ) {
        if (!isAuthenticated(auth)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of(
                            "success", false,
                            "message", "Authentication required"
                    ));
        }

        if (request == null
                || request.getRazorpayOrderId() == null
                || request.getRazorpayOrderId().isBlank()
                || request.getRazorpayPaymentId() == null
                || request.getRazorpayPaymentId().isBlank()
                || request.getRazorpaySignature() == null
                || request.getRazorpaySignature().isBlank()) {

            return ResponseEntity.badRequest()
                    .body(Map.of(
                            "success", false,
                            "message",
                            "Payment verification details are required"
                    ));
        }

        if (request.getOrderId() != null && request.getOrderId() <= 0) {
            return ResponseEntity.badRequest()
                    .body(Map.of(
                            "success", false,
                            "message", "Order ID must be positive"
                    ));
        }

        VerifyPaymentRequest normalizedRequest = new VerifyPaymentRequest(
                request.getOrderId(),
                request.getRazorpayOrderId().trim(),
                request.getRazorpayPaymentId().trim(),
                request.getRazorpaySignature().trim()
        );

        try {
            // PaymentService.verifyPayment returns true on success or throws on rejection/failure.
            paymentService.verifyPayment(normalizedRequest, auth.getName());

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "Payment verified successfully"
            ));

        } catch (ResponseStatusException ex) {
            logger.warn(
                    "Payment verification request rejected: status={}, reasonCode={}",
                    ex.getStatusCode(),
                    classifyRejectionReason(ex.getReason())
            );

            return ResponseEntity.status(ex.getStatusCode())
                    .body(Map.of(
                            "success", false,
                            "message", ex.getReason() != null
                                    ? ex.getReason()
                                    : "Payment verification request rejected"
                    ));

        } catch (RazorpayException ex) {
            logger.error("Razorpay gateway error during payment verification: {}", ex.getClass().getSimpleName());

            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of(
                            "success", false,
                            "message", "Unable to verify payment with gateway"
                    ));

        } catch (Exception ex) {
            logger.error("Payment verification failed: {}", ex.getClass().getSimpleName());

            return ResponseEntity.status(
                    HttpStatus.INTERNAL_SERVER_ERROR
            ).body(Map.of(
                    "success", false,
                    "message", "Unable to verify payment"
            ));
        }
    }
}
