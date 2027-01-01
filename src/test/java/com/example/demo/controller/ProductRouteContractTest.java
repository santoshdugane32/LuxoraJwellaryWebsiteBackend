package com.example.demo.controller;

import com.example.demo.Security.JwtFilter;
import com.example.demo.Security.JwtUtil;
import com.example.demo.config.CorsConfig;
import com.example.demo.config.SecurityConfig;
import com.example.demo.model.GoldRate;
import com.example.demo.model.Product;
import com.example.demo.repository.ProductRepository;
import com.example.demo.service.CustomUserDetailsService;
import com.example.demo.service.GoldRateService;
import com.example.demo.service.PriceService;
import com.example.demo.service.ProductService;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {ProductController.class, CatalogController.class})
@Import({SecurityConfig.class, JwtFilter.class, CorsConfig.class})
class ProductRouteContractTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private ProductRepository products;

    @MockBean
    private ProductService productService;

    @MockBean
    private GoldRateService rates;

    @MockBean
    private PriceService prices;

    @MockBean
    private JwtUtil jwtUtil;

    @MockBean
    private CustomUserDetailsService userDetailsService;

    private void mockBearer(String token, String email, String authority) {
        UserDetails user = new User(email, "hashed", List.of(new SimpleGrantedAuthority(authority)));
        when(jwtUtil.extractEmail(token)).thenReturn(email);
        when(userDetailsService.loadUserByUsername(email)).thenReturn(user);
        when(jwtUtil.validateToken(token, user)).thenReturn(true);
    }

    @Test
    void productsListCategoriesCatalogAndNumericIdResolveCleanly() throws Exception {
        Product ring = new Product(1L, "Lotus Ring", "Gold", null, 5, 22, 2.0, 10.0);
        when(productService.getAllProducts()).thenReturn(List.of(ring));
        when(productService.getProductById(1L)).thenReturn(ring);
        when(productService.getProductById(0L))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid product ID"));
        when(products.findDistinctCategories()).thenReturn(List.of("Ring", "Gold", "gold", "  "));
        when(products.findAll(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(ring)));
        when(rates.getPricingRate()).thenReturn(new GoldRate());
        when(prices.calculatePrice(any(), any())).thenReturn(25000L);

        mvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].name").value("Lotus Ring"));

        mvc.perform(get("/api/products/categories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("Gold"))
                .andExpect(jsonPath("$[1]").value("Ring"))
                .andExpect(jsonPath("$.length()").value(2));

        mvc.perform(get("/api/products/catalog").param("page", "0").param("size", "48"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(48))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.items[0].id").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Lotus Ring"))
                .andExpect(jsonPath("$.items[0].price").value(25000));

        mvc.perform(get("/api/products/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1));

        mvc.perform(get("/api/products/0"))
                .andExpect(status().isBadRequest());

        verify(productService).getAllProducts();
        verify(productService).getProductById(1L);
        verify(productService).getProductById(0L);
        verifyNoMoreInteractions(productService);
    }

    @Test
    void nonNumericIdsAndUnsupportedMethodsNeverMatchProductIdRoutes() throws Exception {
        String validBody = "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":2,\"purity\":22,\"weightInGrams\":3.0,\"makingChargePercent\":10.0}";

        mvc.perform(get("/api/products/unknown"))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/products/99999999999999999999999999"))
                .andExpect(status().isBadRequest());

        mvc.perform(put("/api/products/unknown")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isUnauthorized());

        mvc.perform(delete("/api/products/unknown"))
                .andExpect(status().isUnauthorized());

        mockBearer("user-jwt", "buyer@example.com", "ROLE_USER");
        mvc.perform(put("/api/products/unknown")
                        .header("Authorization", "Bearer user-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isForbidden());

        mockBearer("admin-jwt", "admin@example.com", "ROLE_ADMIN");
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

        verifyNoInteractions(productService);
    }
}
