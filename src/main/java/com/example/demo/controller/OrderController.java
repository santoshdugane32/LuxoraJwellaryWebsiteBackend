package com.example.demo.controller;

import com.example.demo.model.GoldRate;
import com.example.demo.model.Order;
import com.example.demo.model.OrderItem;
import com.example.demo.model.OrderStatus;
import com.example.demo.model.Product;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.ProductRepository;
import com.example.demo.service.GoldRateService;
import com.example.demo.service.OrderService;
import com.example.demo.service.PriceService;
import com.example.demo.service.InventoryService;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private static final Pattern INDIAN_MOBILE_PATTERN = Pattern.compile("^[6-9][0-9]{9}$");
    private static final Pattern INDIAN_PIN_PATTERN = Pattern.compile("^[1-9][0-9]{5}$");

    private final OrderRepository repository;
    private final ProductRepository productRepository;
    private final OrderService orderService;
    private final GoldRateService goldRateService;
    private final PriceService priceService;
    private final InventoryService inventoryService;

    public OrderController(
            OrderRepository repository,
            ProductRepository productRepository,
            OrderService orderService,
            GoldRateService goldRateService,
            PriceService priceService,
            InventoryService inventoryService) {

        this.repository = repository;
        this.productRepository = productRepository;
        this.orderService = orderService;
        this.goldRateService = goldRateService;
        this.priceService = priceService;
        this.inventoryService = inventoryService;
    }

    private String requireAuthentication(Authentication auth) {
        if (auth == null
                || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken
                || auth.getName() == null
                || auth.getName().isBlank()) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }

        return auth.getName().trim().toLowerCase(Locale.ROOT);
    }

    private String requireText(String raw, String fieldLabel, int minLength, int maxLength) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.length() < minLength || trimmed.length() > maxLength) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    fieldLabel + " must be between " + minLength + " and " + maxLength + " characters"
            );
        }
        return trimmed;
    }

    private String normalizeAndValidatePhone(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A valid contact number is required"
            );
        }
        String compact = raw.trim().replaceAll("[\\s\\-()]", "");
        String normalized;
        if (compact.startsWith("+91") && compact.length() == 13) {
            String local = compact.substring(3);
            if (!INDIAN_MOBILE_PATTERN.matcher(local).matches()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Enter a valid 10-digit Indian mobile number"
                );
            }
            normalized = "+91" + local;
        } else if (compact.startsWith("91") && compact.length() == 12) {
            String local = compact.substring(2);
            if (!INDIAN_MOBILE_PATTERN.matcher(local).matches()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Enter a valid 10-digit Indian mobile number"
                );
            }
            normalized = "+91" + local;
        } else if (INDIAN_MOBILE_PATTERN.matcher(compact).matches()) {
            normalized = compact;
        } else {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Enter a valid 10-digit Indian mobile number"
            );
        }
        return normalized;
    }

    private String validatePostalCode(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (!INDIAN_PIN_PATTERN.matcher(trimmed).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Enter a valid 6-digit PIN code"
            );
        }
        return trimmed;
    }

    private String optionalText(String raw, String fieldLabel, int maxLength) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > maxLength) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    fieldLabel + " must be at most " + maxLength + " characters"
            );
        }
        return trimmed;
    }

    // USER - PLACE ORDER
    @PostMapping
    @Transactional
    public Order placeOrder(
            @RequestBody Order order,
            Authentication auth) {

        String userEmail = requireAuthentication(auth);

        if (order == null
                || order.getItems() == null
                || order.getItems().isEmpty()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Order must contain at least one item"
            );
        }

        String recipientName = requireText(order.getRecipientName(), "Recipient name", 2, 120);
        String contactNumber = normalizeAndValidatePhone(order.getContactNumber());
        String addressLine1 = requireText(order.getAddressLine1(), "Address line 1", 5, 200);
        String addressLine2 = optionalText(order.getAddressLine2(), "Address line 2", 200);
        String city = requireText(order.getCity(), "City", 2, 100);
        String state = requireText(order.getState(), "State", 2, 100);
        String postalCode = validatePostalCode(order.getPostalCode());

        GoldRate rate = goldRateService.getPricingRate();

        if (rate == null) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Gold rate is currently unavailable"
            );
        }

        // Aggregate duplicate productId entries first so stock/quantity limits cannot be bypassed.
        Map<Long, Integer> aggregatedQuantities = new TreeMap<>();
        for (OrderItem requestedItem : order.getItems()) {
            if (requestedItem == null
                    || requestedItem.getProductId() == null
                    || requestedItem.getQuantity() == null
                    || requestedItem.getQuantity() <= 0
                    || requestedItem.getQuantity() > 100) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invalid product ID or quantity"
                );
            }

            long mergedQty;
            try {
                mergedQty = Math.addExact(
                        aggregatedQuantities.getOrDefault(requestedItem.getProductId(), 0),
                        requestedItem.getQuantity()
                );
            } catch (ArithmeticException ex) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invalid product quantity"
                );
            }

            if (mergedQty > 100) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Maximum quantity per product is 100"
                );
            }

            aggregatedQuantities.put(requestedItem.getProductId(), (int) mergedQty);
        }

        // Construct a brand-new Order entity so client-supplied timestamps/status/id are never persisted.
        Order cleanOrder = new Order();
        cleanOrder.setId(null);
        cleanOrder.setUserEmail(userEmail);
        cleanOrder.setStatus(OrderStatus.PENDING);
        cleanOrder.setOrderDate(LocalDateTime.now());
        cleanOrder.setRecipientName(recipientName);
        cleanOrder.setContactNumber(contactNumber);
        cleanOrder.setAddressLine1(addressLine1);
        cleanOrder.setAddressLine2(addressLine2);
        cleanOrder.setCity(city);
        cleanOrder.setState(state);
        cleanOrder.setPostalCode(postalCode);

        long totalAmount = 0L;
        List<OrderItem> validatedItems = new ArrayList<>();

        for (Map.Entry<Long, Integer> entry : aggregatedQuantities.entrySet()) {
            Long productId = entry.getKey();
            int quantity = entry.getValue();

            Product product = productRepository
                    .findByIdForUpdate(productId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Product not found"
                    ));

            if (product.getStock() == null
                    || product.getStock() < quantity) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Not enough stock for " + product.getName()
                );
            }

            long unitPrice;
            try {
                unitPrice = priceService.calculatePrice(product, rate);
            } catch (IllegalArgumentException | ArithmeticException ex) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invalid product pricing parameters"
                );
            }

            if (unitPrice <= 0) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invalid price for " + product.getName()
                );
            }

            try {
                long itemTotal = Math.multiplyExact(unitPrice, (long) quantity);
                totalAmount = Math.addExact(totalAmount, itemTotal);
            } catch (ArithmeticException ex) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Order amount is too large"
                );
            }

            // Create a clean item using trusted server-side product data.
            OrderItem item = new OrderItem();
            item.setProductId(product.getId());
            item.setProductName(product.getName());
            item.setQuantity(quantity);
            // Store the unit-price snapshot.
            item.setPrice((double) unitPrice);
            item.setOrder(cleanOrder);

            validatedItems.add(item);
        }

        cleanOrder.setItems(validatedItems);
        cleanOrder.setTotalAmount((double) totalAmount);

        // Reserve stock before opening checkout. Cancellation releases it.
        inventoryService.deduct(cleanOrder);

        return repository.save(cleanOrder);
    }

    // USER - PAGINATED ORDERS
    @GetMapping("/user")
    public Page<Order> getUserOrders(
            Authentication auth,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "5") int size,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) String search) {

        String email = requireAuthentication(auth);

        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid pagination values"
            );
        }

        Pageable pageable = PageRequest.of(page, size, org.springframework.data.domain.Sort.by(
                org.springframework.data.domain.Sort.Direction.DESC, "id"));

        if (search != null && !search.isBlank() && status != null) {
            return repository.searchByUserStatusAndKeyword(
                    email, status, search.trim(), pageable
            );
        }

        if (search != null && !search.isBlank()) {
            return repository.searchByUserAndKeyword(
                    email, search.trim(), pageable
            );
        }

        if (status != null) {
            return repository.findByUserEmailAndStatus(
                    email, status, pageable
            );
        }

        return repository.findByUserEmail(email, pageable);
    }

    // USER - ALL MY ORDERS
    @GetMapping("/my-orders")
    public List<Order> getMyOrders(Authentication auth) {
        String email = requireAuthentication(auth);
        return orderService.getOrdersByEmail(email);
    }
}
