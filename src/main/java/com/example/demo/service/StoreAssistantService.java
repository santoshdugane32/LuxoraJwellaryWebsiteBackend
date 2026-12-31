package com.example.demo.service;

import com.example.demo.model.Order;
import com.example.demo.model.Product;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.ProductRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.regex.Pattern;

/** Answers locally from store records. No external model is called. */
@Service
public class StoreAssistantService {
    private static final Pattern ORDER_ID = Pattern.compile("(?i)(?:order\\s*#?\\s*|#)(\\d{1,18})");
    private static final Set<String> STOP = Set.of("what", "which", "have", "your", "show", "tell", "about", "please", "price", "prices", "product", "products", "jewellery", "jewelry", "available", "much", "find", "looking", "does", "with", "this", "that", "from", "order", "orders", "tracking", "delivery", "status", "thanks", "some", "want", "like", "for", "the", "are", "can", "you", "any", "has", "how");
    private final ProductRepository products;
    private final OrderRepository orders;
    private final GoldRateService rates;
    private final PriceService prices;

    public StoreAssistantService(ProductRepository products, OrderRepository orders, GoldRateService rates,
            PriceService prices) {
        this.products = products; this.orders = orders; this.rates = rates; this.prices = prices;
    }
    public record ProductFact(Long id, String name, String category, Integer stock, Integer purity, Double weightInGrams, Long price) {}
    public record OrderFact(Long id, String status, String carrier, String trackingNumber) {}
    public record Reply(String answer, boolean aiGenerated, List<ProductFact> products, List<OrderFact> orders) {}

    public Reply answer(String question, String email) {
        return answer(question, email, null);
    }

    public Reply answer(String question, String email, String previousQuestion) {
        if (question == null || question.isBlank() || question.trim().length() > 500)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a question up to 500 characters");
        question = question.trim();
        boolean followUp = previousQuestion != null && !previousQuestion.isBlank() && previousQuestion.length() <= 500
                && Pattern.compile("\\b(it|its|that|those|them|this)\\b|^and\\b", Pattern.CASE_INSENSITIVE).matcher(question).find();
        String lookup = followUp ? previousQuestion + " " + question : question;
        String lower = lookup.toLowerCase(Locale.ROOT);
        boolean orderQuestion = Pattern.compile("\\b(order|orders|track|tracking|shipment|shipped|delivery|delivered|package)\\b|#\\d+", Pattern.CASE_INSENSITIVE).matcher(lookup).find();
        if (orderQuestion && (email == null || email.isBlank()))
            return new Reply("Please sign in to check your order status in My orders.", false, List.of(), List.of());
        List<OrderFact> orderFacts = new ArrayList<>();
        if (orderQuestion) {
            var match = ORDER_ID.matcher(lookup);
            List<Order> found = match.find() ? orders.findByIdAndUserEmail(Long.valueOf(match.group(1)), email).stream().toList()
                    : orders.findByUserEmail(email, PageRequest.of(0, 5, Sort.by(Sort.Direction.DESC, "id"))).getContent();
            for (Order order : found) orderFacts.add(new OrderFact(order.getId(), order.getStatus() == null ? "UNKNOWN" : order.getStatus().name(),
                    order.getShippingCarrier(), order.getTrackingNumber()));
        }
        List<ProductFact> productFacts = new ArrayList<>();
        if (!orderQuestion) {
            Map<Long, Product> found = new LinkedHashMap<>();
            List<String> terms = Arrays.stream(lower.split("[^\\p{L}\\p{N}]+"))
                    .filter(t -> t.length() >= 3 && !STOP.contains(t)).distinct()
                    .sorted(Comparator.comparingInt(String::length).reversed()).limit(5).toList();
            for (String raw : terms) {
                String term = raw.length() > 3 && raw.endsWith("s") ? raw.substring(0, raw.length() - 1) : raw;
                for (Product product : products.findByNameContainingIgnoreCaseOrCategoryContainingIgnoreCase(term, term, PageRequest.of(0, 8)).getContent())
                    found.putIfAbsent(product.getId(), product);
                if (!found.isEmpty()) break;
            }
            if (found.isEmpty()) for (Product product : products.findAll(PageRequest.of(0, 8, Sort.by("id"))).getContent()) found.put(product.getId(), product);
            com.example.demo.model.GoldRate rate = null;
            try { rate = rates.getPricingRate(); } catch (ResponseStatusException ignored) { }
            for (Product product : found.values()) {
                Long price = null;
                try { if (rate != null) price = prices.calculatePrice(product, rate); } catch (IllegalArgumentException | ArithmeticException ignored) { }
                productFacts.add(new ProductFact(product.getId(), product.getName(), product.getCategory(), product.getStock(),
                        product.getPurity(), product.getWeightInGrams(), price));
            }
        }
        String answer;
        if (orderQuestion) {
            answer = orderFacts.isEmpty() ? "No matching orders were found in your account." :
                    "Your orders: " + String.join("; ", orderFacts.stream().map(o ->
                            "#" + o.id() + " - " + o.status().replace('_', ' ') +
                            (o.trackingNumber() == null || o.trackingNumber().isBlank() ? "" :
                                    " (tracking: " + (o.carrier() == null ? "" : o.carrier() + " ") + o.trackingNumber() + ")")
                    ).toList()) + ". Open My orders for details.";
        } else if (productFacts.isEmpty()) {
            answer = "No products are available to show right now. Please check Collections.";
        } else {
            answer = "Catalog results: " + String.join("; ", productFacts.stream().map(p ->
                    p.name() + (p.purity() == null ? "" : " (" + p.purity() + "K)") +
                    (p.price() == null ? " - price unavailable" : " - ₹" + p.price()) +
                    (p.stock() == null ? "" : p.stock() > 0 ? " - in stock" : " - out of stock")
            ).toList()) + ". Prices are estimates until checkout.";
        }
        return new Reply(answer, false, productFacts, orderFacts);
    }
}
