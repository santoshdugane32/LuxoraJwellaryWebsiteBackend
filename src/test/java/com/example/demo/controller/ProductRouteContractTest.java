package com.example.demo.controller;

import com.example.demo.Security.JwtFilter;
import com.example.demo.Security.JwtUtil;
import com.example.demo.config.CorsConfig;
import com.example.demo.config.SecurityConfig;
import com.example.demo.model.GoldRate;
import com.example.demo.model.Order;
import com.example.demo.model.OrderStatus;
import com.example.demo.model.Product;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.ProductRepository;
import com.example.demo.service.CustomUserDetailsService;
import com.example.demo.service.GoldRateService;
import com.example.demo.service.PriceService;
import com.example.demo.service.ProductService;
import com.example.demo.service.StoreAssistantService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {ProductController.class, CatalogController.class, StoreAssistantController.class})
@Import({SecurityConfig.class, JwtFilter.class, CorsConfig.class, StoreAssistantService.class})
class ProductRouteContractTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private ProductRepository products;

    @MockBean
    private ProductService productService;

    @MockBean
    private OrderRepository orders;

    @MockBean
    private GoldRateService rates;

    @MockBean
    private PriceService prices;

    @MockBean
    private JwtUtil jwtUtil;

    @MockBean
    private CustomUserDetailsService userDetailsService;

    private void mockUserBearer(String token, String email) {
        UserDetails user = new User(email, "hashed", List.of(new SimpleGrantedAuthority("ROLE_USER")));
        when(jwtUtil.extractEmail(token)).thenReturn(email);
        when(userDetailsService.loadUserByUsername(email)).thenReturn(user);
        when(jwtUtil.validateToken(token, user)).thenReturn(true);
    }

    private void mockAdminBearer(String token, String email) {
        UserDetails admin = new User(email, "hashed", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        when(jwtUtil.extractEmail(token)).thenReturn(email);
        when(userDetailsService.loadUserByUsername(email)).thenReturn(admin);
        when(jwtUtil.validateToken(token, admin)).thenReturn(true);
    }

    @Test
    void catalogCategoriesCountAssistantAndNumericIdResolveToTheirOwnHandlers() throws Exception {
        Product ring = new Product(1L, "Lotus Ring", "Gold", null, 5, 22, 2.0, 10.0);
        when(productService.getAllProducts()).thenReturn(List.of(ring));
        when(productService.getProductById(1L)).thenReturn(ring);
        when(productService.getProductById(0L))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid product ID"));
        when(products.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(ring)));
        when(products.findByCategoryIgnoreCaseAndNameContainingIgnoreCase(eq("Gold"), eq("ring"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(ring)));
        when(products.findByNameContainingIgnoreCaseOrCategoryContainingIgnoreCase(eq("ring"), eq("ring"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(ring)));
        when(products.findDistinctCategories()).thenReturn(List.of("Ring", "Gold", "gold", "  "));
        when(products.count()).thenReturn(11L);
        when(rates.getPricingRate()).thenReturn(new GoldRate());
        when(prices.calculatePrice(any(), any())).thenReturn(100L);

        mvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].name").value("Lotus Ring"));

        mvc.perform(get("/api/products/catalog").param("page", "0").param("size", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].name").value("Lotus Ring"));

        mvc.perform(get("/api/products/catalog")
                        .param("page", "0")
                        .param("size", "48")
                        .param("category", "Gold")
                        .param("keyword", "ring"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(1));

        mvc.perform(get("/api/products/categories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("Gold"))
                .andExpect(jsonPath("$[1]").value("Ring"))
                .andExpect(jsonPath("$.length()").value(2));

        mvc.perform(get("/api/products/count"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(11));

        mvc.perform(get("/api/products/assistant").param("question", "ring"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiGenerated").value(false))
                .andExpect(jsonPath("$.products[0].name").value("Lotus Ring"));

        mvc.perform(get("/api/products/assistant"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Enter a question up to 500 characters"));

        mvc.perform(get("/api/products/assistant").param("question", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Enter a question up to 500 characters"));

        mvc.perform(get("/api/products/assistant").param("question", "x".repeat(501)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Enter a question up to 500 characters"));

        mvc.perform(get("/api/products/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1));

        mvc.perform(get("/api/products/0"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/products/unknown"))
                .andExpect(status().isNotFound());

        verify(productService).getAllProducts();
        verify(productService).getProductById(1L);
        verify(productService).getProductById(0L);
        verifyNoMoreInteractions(productService);
    }

    @Test
    void assistantChatRequiresAuthAndScopesOrderLookupToSignedInUser() throws Exception {
        mvc.perform(post("/api/assistant/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Track order #42\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Authentication required"));

        verifyNoInteractions(orders);

        mockUserBearer("user-jwt", "Buyer@Example.com");
        Order order = new Order();
        order.setId(42L);
        order.setStatus(OrderStatus.SHIPPED);
        when(orders.findByIdAndUserEmail(42L, "buyer@example.com")).thenReturn(Optional.of(order));

        mvc.perform(post("/api/assistant/chat")
                        .header("Authorization", "Bearer user-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Track order #42\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiGenerated").value(false))
                .andExpect(jsonPath("$.orders[0].id").value(42))
                .andExpect(jsonPath("$.orders[0].status").value("SHIPPED"));

        mvc.perform(post("/api/assistant/chat")
                        .header("Authorization", "Bearer user-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Enter a question up to 500 characters"));

        mvc.perform(post("/api/assistant/chat")
                        .header("Authorization", "Bearer user-jwt"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Enter a question up to 500 characters"));

        verify(orders).findByIdAndUserEmail(42L, "buyer@example.com");
    }

    @Test
    void nonNumericProductPathsAndUnsupportedMethodsPreserveAuthorizationAndStatusCodes() throws Exception {
        String validBody = "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":2,\"purity\":22,\"weightInGrams\":3.0,\"makingChargePercent\":10.0}";

        // Public GET unknown returns 404; overflow numeric ID returns 400
        mvc.perform(get("/api/products/unknown"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/products/99999999999999999999999999"))
                .andExpect(status().isBadRequest());

        // Write routes remain protected before route dispatch
        mvc.perform(put("/api/products/unknown")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/products/unknown"))
                .andExpect(status().isUnauthorized());

        mockUserBearer("user-jwt", "buyer@example.com");
        mvc.perform(put("/api/products/unknown")
                        .header("Authorization", "Bearer user-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/products/unknown")
                        .header("Authorization", "Bearer user-jwt"))
                .andExpect(status().isForbidden());

        // ADMIN hitting unknown non-numeric ID gets 404; unsupported method on known GET route gets 405
        mockAdminBearer("admin-jwt", "admin@example.com");
        mvc.perform(put("/api/products/unknown")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/products/unknown")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isNotFound());

        mvc.perform(put("/api/products/catalog")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(delete("/api/products/categories")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(delete("/api/products/assistant")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(post("/api/products/catalog")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(productService);
    }
}
