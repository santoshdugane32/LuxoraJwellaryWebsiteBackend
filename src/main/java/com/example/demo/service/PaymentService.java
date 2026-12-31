
package com.example.demo.service;

import com.example.demo.dto.VerifyPaymentRequest;
import com.example.demo.model.Order;
import com.example.demo.model.OrderStatus;
import com.example.demo.model.Payment;
import com.example.demo.model.PaymentStatus;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.PaymentRepository;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.razorpay.Utils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

@Service
public class PaymentService {

    private static final Logger logger = LoggerFactory.getLogger(PaymentService.class);

    private final RazorpayClient razorpayClient;
    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;

    @Autowired
    private InventoryService inventoryService;
    private final TransactionTemplate readTransactionTemplate;
    private final TransactionTemplate writeTransactionTemplate;

    @PersistenceContext
    private EntityManager entityManager;

    @Value("${razorpay.key.id:}")
    private String razorpayKeyId;

    @Value("${razorpay.key.secret:}")
    private String razorpaySecret;

    public PaymentService(
            RazorpayClient razorpayClient,
            PaymentRepository paymentRepository,
            OrderRepository orderRepository
    ) {
        this(razorpayClient, paymentRepository, orderRepository, null);
    }

    @Autowired
    public PaymentService(
            RazorpayClient razorpayClient,
            PaymentRepository paymentRepository,
            OrderRepository orderRepository,
            PlatformTransactionManager transactionManager
    ) {
        this.razorpayClient = razorpayClient;
        this.paymentRepository = paymentRepository;
        this.orderRepository = orderRepository;
        if (transactionManager != null) {
            TransactionTemplate readTx = new TransactionTemplate(transactionManager);
            readTx.setReadOnly(true);
            this.readTransactionTemplate = readTx;
            this.writeTransactionTemplate = new TransactionTemplate(transactionManager);
        } else {
            this.readTransactionTemplate = null;
            this.writeTransactionTemplate = null;
        }
    }

    private record CreateOrderPlan(
            Long orderId,
            long amountInRupees,
            long expectedPaise,
            String expectedReceipt,
            String normalizedUserEmail,
            boolean reuseExisting,
            String existingRazorpayOrderId,
            PaymentStatus snapshotStatus,
            String snapshotRazorpayOrderId
    ) {}

    private record VerifyPlan(
            Long paymentOrderId,
            String requestRazorpayOrderId,
            String requestRazorpayPaymentId,
            String requestRazorpaySignature,
            String normalizedUserEmail,
            boolean alreadyVerified,
            long expectedAmountPaise,
            String expectedCurrency
    ) {}

    private <T> T executeRead(Supplier<T> action) {
        if (readTransactionTemplate == null) {
            return action.get();
        }
        return readTransactionTemplate.execute(status -> action.get());
    }

    private <T> T executeWrite(Supplier<T> action) {
        if (writeTransactionTemplate == null) {
            return action.get();
        }
        return writeTransactionTemplate.execute(status -> action.get());
    }

    public com.razorpay.Order createOrder(
            Long orderId,
            String userEmail
    ) throws RazorpayException {

        if (orderId == null || isBlank(userEmail)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid order details"
            );
        }

        String normalizedUserEmail = userEmail.trim();

        // Phase 1: short read-only DB transaction (no Razorpay HTTP calls while holding a DB connection).
        CreateOrderPlan plan = executeRead(() -> {
            Order order = orderRepository.findById(orderId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Order not found"
                    ));

            validateOwnership(order, normalizedUserEmail);

            if (order.getStatus() != OrderStatus.PENDING) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This order is not awaiting payment"
                );
            }

            long amountInRupees = extractWholeRupees(order.getTotalAmount());

            Payment existingPayment = paymentRepository
                    .findByOrderId(orderId)
                    .orElse(null);

            if (existingPayment != null
                    && existingPayment.getStatus() == PaymentStatus.SUCCESS) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This order is already paid"
                );
            }

            if (existingPayment != null
                    && existingPayment.getStatus() == PaymentStatus.REFUNDED) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This payment has already been refunded"
                );
            }

            if (isBlank(razorpayKeyId) || isBlank(razorpaySecret)) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Payment gateway is not configured"
                );
            }

            long expectedPaise = Math.multiplyExact(amountInRupees, 100L);
            String expectedReceipt = "ORDER_" + orderId;

            if (existingPayment != null
                    && existingPayment.getStatus() == PaymentStatus.CREATED
                    && !isBlank(existingPayment.getRazorpayOrderId())) {

                if (existingPayment.getOrderId() != null
                        && !orderId.equals(existingPayment.getOrderId())) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Stored payment does not match this order"
                    );
                }

                if (existingPayment.getAmount() == null
                        || existingPayment.getAmount() != amountInRupees) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Stored payment amount does not match the order total"
                    );
                }

                String storedCurrency = normalizeCurrency(existingPayment.getCurrency(), true);
                if (!"INR".equals(storedCurrency)) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Stored payment currency is invalid"
                    );
                }

                return new CreateOrderPlan(
                        orderId,
                        amountInRupees,
                        expectedPaise,
                        expectedReceipt,
                        normalizedUserEmail,
                        true,
                        existingPayment.getRazorpayOrderId().trim(),
                        existingPayment.getStatus(),
                        existingPayment.getRazorpayOrderId().trim()
                );
            }

            return new CreateOrderPlan(
                    orderId,
                    amountInRupees,
                    expectedPaise,
                    expectedReceipt,
                    normalizedUserEmail,
                    false,
                    null,
                    existingPayment != null ? existingPayment.getStatus() : null,
                    existingPayment != null ? existingPayment.getRazorpayOrderId() : null
            );
        });

        // Phase 2: remote Razorpay HTTP call outside any database transaction.
        if (plan.reuseExisting()) {
            com.razorpay.Order existingRazorpayOrder =
                    razorpayClient.orders.fetch(plan.existingRazorpayOrderId());

            if (existingRazorpayOrder == null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Unable to retrieve existing payment order from Razorpay"
                );
            }

            String status = requireNonBlankString(
                    existingRazorpayOrder.get("status"),
                    "Razorpay returned an invalid order status",
                    HttpStatus.BAD_GATEWAY
            );

            if ("created".equalsIgnoreCase(status)) {
                String fetchedId = requireNonBlankString(
                        existingRazorpayOrder.get("id"),
                        "Razorpay returned an order without a valid ID",
                        HttpStatus.BAD_GATEWAY
                );
                long fetchedAmount = parseExactPaise(
                        existingRazorpayOrder.get("amount"),
                        "Razorpay returned an invalid order amount",
                        HttpStatus.BAD_GATEWAY
                );
                String fetchedCurrency = normalizeCurrency(
                        requireNonBlankString(
                                existingRazorpayOrder.get("currency"),
                                "Razorpay returned an invalid order currency",
                                HttpStatus.BAD_GATEWAY
                        ),
                        false
                );
                String fetchedReceipt = requireNonBlankString(
                        existingRazorpayOrder.get("receipt"),
                        "Razorpay returned an invalid order receipt",
                        HttpStatus.BAD_GATEWAY
                );

                if (!plan.existingRazorpayOrderId().equals(fetchedId)
                        || fetchedAmount != plan.expectedPaise()
                        || !"INR".equals(fetchedCurrency)
                        || !plan.expectedReceipt().equals(fetchedReceipt)) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Existing Razorpay order does not match this order"
                    );
                }

                return existingRazorpayOrder;
            }

            if ("paid".equalsIgnoreCase(status)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Payment may already be completed. Please check your order status."
                );
            }

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The previous payment attempt is no longer active. Please contact support."
            );
        }

        JSONObject options = new JSONObject();
        options.put("amount", plan.expectedPaise());
        options.put("currency", "INR");
        options.put("receipt", plan.expectedReceipt());

        com.razorpay.Order razorpayOrder =
                razorpayClient.orders.create(options);

        if (razorpayOrder == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Razorpay returned an empty order response"
            );
        }

        String razorpayOrderId = requireNonBlankString(
                razorpayOrder.get("id"),
                "Razorpay returned an order without a valid ID",
                HttpStatus.BAD_GATEWAY
        );

        long createdAmount = parseExactPaise(
                razorpayOrder.get("amount"),
                "Razorpay returned an invalid order amount",
                HttpStatus.BAD_GATEWAY
        );
        String createdCurrency = normalizeCurrency(
                requireNonBlankString(
                        razorpayOrder.get("currency"),
                        "Razorpay returned an invalid order currency",
                        HttpStatus.BAD_GATEWAY
                ),
                false
        );
        String createdReceipt = requireNonBlankString(
                razorpayOrder.get("receipt"),
                "Razorpay returned an invalid order receipt",
                HttpStatus.BAD_GATEWAY
        );

        if (createdAmount != plan.expectedPaise()
                || !"INR".equals(createdCurrency)
                || !plan.expectedReceipt().equals(createdReceipt)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Razorpay returned an order that does not match this order"
            );
        }

        // Phase 3: short write DB transaction (no HTTP calls). Clear OSIV L1 cache, acquire Order FOR UPDATE lock,
        // re-read Payment fresh, and flush to surface unique-constraint conflicts cleanly.
        try {
            executeWrite(() -> {
                if (entityManager != null) {
                    entityManager.clear();
                }

                Order currentOrder = orderRepository.findByIdForUpdate(plan.orderId())
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "Order not found"
                        ));

                validateOwnership(currentOrder, plan.normalizedUserEmail());

                if (currentOrder.getStatus() != OrderStatus.PENDING) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "This order is not awaiting payment"
                    );
                }

                long currentAmountInRupees = extractWholeRupees(currentOrder.getTotalAmount());
                if (currentAmountInRupees != plan.amountInRupees()) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Order total changed while creating payment order. Please retry."
                    );
                }

                Payment currentPayment = paymentRepository
                        .findByOrderId(plan.orderId())
                        .orElse(null);

                if (currentPayment != null) {
                    if (currentPayment.getStatus() == PaymentStatus.SUCCESS) {
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "This order is already paid"
                        );
                    }
                    if (currentPayment.getStatus() == PaymentStatus.REFUNDED) {
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "This payment has already been refunded"
                        );
                    }
                    boolean changedDuringGatewayCall =
                            currentPayment.getStatus() != plan.snapshotStatus()
                                    || !Objects.equals(currentPayment.getRazorpayOrderId(), plan.snapshotRazorpayOrderId());
                    if (changedDuringGatewayCall) {
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "A concurrent payment order request is already in progress. Please retry."
                        );
                    }
                }

                Payment payment = currentPayment != null
                        ? currentPayment
                        : new Payment();

                payment.setOrderId(plan.orderId());
                payment.setRazorpayOrderId(razorpayOrderId);
                payment.setRazorpayPaymentId(null);
                payment.setRazorpaySignature(null);
                payment.setAmount(plan.amountInRupees());
                payment.setCurrency("INR");
                payment.setStatus(PaymentStatus.CREATED);
                payment.setPaymentTime(null);

                paymentRepository.save(payment);
                paymentRepository.flush();
                return null;
            });
        } catch (DataIntegrityViolationException ex) {
            logger.warn(
                    "Payment order write hit data integrity violation: rootCause={}, sqlState={}",
                    ex.getMostSpecificCause().getClass().getSimpleName(),
                    extractSqlState(ex)
            );
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A concurrent payment order request is already in progress. Please retry."
            );
        }

        return razorpayOrder;
    }

    public boolean verifyPayment(
            VerifyPaymentRequest request,
            String userEmail
    ) throws RazorpayException {

        if (request == null
                || isBlank(request.getRazorpayOrderId())
                || isBlank(request.getRazorpayPaymentId())
                || isBlank(request.getRazorpaySignature())
                || isBlank(userEmail)) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid payment verification details"
            );
        }

        String requestRazorpayOrderId = request.getRazorpayOrderId().trim();
        String requestRazorpayPaymentId = request.getRazorpayPaymentId().trim();
        String requestRazorpaySignature = request.getRazorpaySignature().trim();
        String normalizedUserEmail = userEmail.trim();

        // Phase 1: short read-only DB transaction (validate ownership, replay state, and secret config).
        VerifyPlan plan = executeRead(() -> {
            Payment payment = paymentRepository
                    .findByRazorpayOrderId(requestRazorpayOrderId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Payment record not found"
                    ));

            if (payment.getOrderId() == null) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Stored payment is missing an associated order"
                );
            }

            Order order = orderRepository.findById(payment.getOrderId())
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Order not found"
                    ));

            validateOwnership(order, normalizedUserEmail);

            if (request.getOrderId() != null
                    && !request.getOrderId().equals(payment.getOrderId())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Payment does not belong to the specified order"
                );
            }

            if (payment.getStatus() == PaymentStatus.SUCCESS) {
                if (payment.getRazorpayPaymentId() != null
                        && requestRazorpayPaymentId.equals(payment.getRazorpayPaymentId().trim())) {
                    return new VerifyPlan(
                            payment.getOrderId(),
                            requestRazorpayOrderId,
                            requestRazorpayPaymentId,
                            requestRazorpaySignature,
                            normalizedUserEmail,
                            true,
                            0L,
                            "INR"
                    );
                }

                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "A different payment has already been recorded"
                );
            }

            if (payment.getStatus() != PaymentStatus.CREATED) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This payment cannot be verified"
                );
            }

            if (isBlank(razorpaySecret)) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Payment gateway is not configured"
                );
            }

            return new VerifyPlan(
                    payment.getOrderId(),
                    requestRazorpayOrderId,
                    requestRazorpayPaymentId,
                    requestRazorpaySignature,
                    normalizedUserEmail,
                    false,
                    0L,
                    normalizeCurrency(payment.getCurrency(), true)
            );
        });

        if (plan.alreadyVerified()) {
            return true;
        }

        // Phase 2: signature verification strictly before calling Razorpay HTTP (outside any DB transaction).
        JSONObject attributes = new JSONObject();
        attributes.put("razorpay_order_id", plan.requestRazorpayOrderId());
        attributes.put("razorpay_payment_id", plan.requestRazorpayPaymentId());
        attributes.put("razorpay_signature", plan.requestRazorpaySignature());

        boolean verified;

        try {
            verified = Utils.verifyPaymentSignature(
                    attributes,
                    razorpaySecret
            );
        } catch (RazorpayException | IllegalArgumentException ex) {
            verified = false;
        }

        if (!verified) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Payment signature verification failed"
            );
        }

        // Fetch the actual payment status from Razorpay.
        com.razorpay.Payment razorpayPayment =
                razorpayClient.payments.fetch(plan.requestRazorpayPaymentId());

        if (razorpayPayment == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Razorpay returned an empty payment response"
            );
        }

        String razorpayOrderId = requireNonBlankString(
                razorpayPayment.get("order_id"),
                "Invalid payment details returned by Razorpay",
                HttpStatus.BAD_REQUEST
        );
        String razorpayStatus = requireNonBlankString(
                razorpayPayment.get("status"),
                "Invalid payment details returned by Razorpay",
                HttpStatus.BAD_REQUEST
        );
        String razorpayCurrency = normalizeCurrency(
                requireNonBlankString(
                        razorpayPayment.get("currency"),
                        "Invalid payment details returned by Razorpay",
                        HttpStatus.BAD_REQUEST
                ),
                false
        );

        long razorpayAmount = parseExactPaise(
                razorpayPayment.get("amount"),
                "Invalid payment amount returned by Razorpay",
                HttpStatus.BAD_REQUEST
        );

        // Phase 3: short write DB transaction (no HTTP calls). Clear OSIV L1 cache, lock Order FOR UPDATE
        // (same Order -> Payment lock order as createOrder to prevent deadlocks), and re-read Payment fresh.
        try {
            return executeWrite(() -> {
                if (entityManager != null) {
                    entityManager.clear();
                }

                Order order = orderRepository.findByIdForUpdate(plan.paymentOrderId())
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "Order not found"
                        ));

                validateOwnership(order, plan.normalizedUserEmail());

                Payment payment = paymentRepository
                        .findByRazorpayOrderId(plan.requestRazorpayOrderId())
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "Payment record not found"
                        ));

                if (payment.getOrderId() == null) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Stored payment is missing an associated order"
                    );
                }

                if (!plan.paymentOrderId().equals(payment.getOrderId())) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Stored payment does not match this order"
                    );
                }

                if (request.getOrderId() != null
                        && !request.getOrderId().equals(payment.getOrderId())) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Payment does not belong to the specified order"
                    );
                }

                if (payment.getStatus() == PaymentStatus.SUCCESS) {
                    if (payment.getRazorpayPaymentId() != null
                            && plan.requestRazorpayPaymentId().equals(payment.getRazorpayPaymentId().trim())) {
                        return true;
                    }

                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "A different payment has already been recorded"
                    );
                }

                if (payment.getStatus() != PaymentStatus.CREATED) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "This payment cannot be verified"
                    );
                }

                if (payment.getAmount() == null || payment.getAmount() <= 0) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Invalid stored payment amount"
                    );
                }

                long orderAmountInRupees = extractWholeRupees(order.getTotalAmount());
                if (payment.getAmount() != orderAmountInRupees) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Stored payment amount does not match the order total"
                    );
                }

                long expectedAmount;

                try {
                    expectedAmount = Math.multiplyExact(
                            payment.getAmount(),
                            100L
                    );
                } catch (ArithmeticException ex) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Invalid stored payment amount"
                    );
                }

                String expectedCurrency = normalizeCurrency(payment.getCurrency(), true);

                if (!plan.requestRazorpayOrderId().equals(razorpayOrderId)
                        || razorpayAmount != expectedAmount
                        || !expectedCurrency.equals(razorpayCurrency)
                        || !"INR".equals(razorpayCurrency)) {

                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Payment details do not match the order"
                    );
                }

                if ("authorized".equalsIgnoreCase(razorpayStatus)) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Payment is authorized but not captured yet"
                    );
                }

                if ("failed".equalsIgnoreCase(razorpayStatus)) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Payment failed. Please try again."
                    );
                }

                if (!"captured".equalsIgnoreCase(razorpayStatus)) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Payment has not been captured successfully"
                    );
                }

                if (order.getStatus() != OrderStatus.PENDING) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Order is no longer awaiting payment"
                    );
                }

                LocalDateTime now = LocalDateTime.now();

                payment.setRazorpayPaymentId(plan.requestRazorpayPaymentId());
                payment.setRazorpaySignature(plan.requestRazorpaySignature());
                payment.setPaymentTime(now);
                inventoryService.deduct(order);
                payment.setStatus(PaymentStatus.SUCCESS);

                order.setStatus(OrderStatus.CONFIRMED);
                order.setConfirmedAt(now);

                paymentRepository.save(payment);
                orderRepository.save(order);
                paymentRepository.flush();

                return true;
            });
        } catch (DataIntegrityViolationException ex) {
            logger.warn(
                    "Payment verification write hit data integrity violation: rootCause={}, sqlState={}",
                    ex.getMostSpecificCause().getClass().getSimpleName(),
                    extractSqlState(ex)
            );
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Payment could not be recorded due to a conflicting update. Please check your order status."
            );
        }
    }

    private long extractWholeRupees(Double totalAmount) {
        if (totalAmount == null || !Double.isFinite(totalAmount) || totalAmount <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid order amount"
            );
        }

        try {
            long rupees = BigDecimal.valueOf(totalAmount).longValueExact();
            Math.multiplyExact(rupees, 100L);
            return rupees;
        } catch (ArithmeticException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Order total must be a whole number of rupees"
            );
        }
    }

    private String requireNonBlankString(Object value, String message, HttpStatus status) {
        if (!(value instanceof String str) || str.isBlank()) {
            throw new ResponseStatusException(status, message);
        }
        return str.trim();
    }

    private long parseExactPaise(Object value, String message, HttpStatus status) {
        if (!(value instanceof Number)) {
            throw new ResponseStatusException(status, message);
        }

        try {
            return new BigDecimal(value.toString()).longValueExact();
        } catch (NumberFormatException | ArithmeticException ex) {
            throw new ResponseStatusException(status, message);
        }
    }

    private String normalizeCurrency(String currency, boolean defaultInrWhenBlank) {
        if (currency == null || currency.isBlank()) {
            return defaultInrWhenBlank ? "INR" : "";
        }
        return currency.trim().toUpperCase(Locale.ROOT);
    }

    private void validateOwnership(
            Order order,
            String userEmail
    ) {
        if (order.getUserEmail() == null
                || isBlank(userEmail)
                || !order.getUserEmail().equalsIgnoreCase(userEmail)) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You are not authorized to access this order"
            );
        }
    }

    private String extractSqlState(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof SQLException sqlEx) {
                String state = sqlEx.getSQLState();
                return (state != null && !state.isBlank()) ? state : "UNKNOWN";
            }
            cursor = cursor.getCause();
        }
        return "UNKNOWN";
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
