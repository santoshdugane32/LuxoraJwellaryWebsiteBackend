package com.example.demo.controller;

import com.example.demo.Security.JwtFilter;
import com.example.demo.Security.JwtUtil;
import com.example.demo.config.CorsConfig;
import com.example.demo.config.SecurityConfig;
import com.example.demo.model.Product;
import com.example.demo.repository.ProductRepository;
import com.example.demo.service.CustomUserDetailsService;
import com.example.demo.service.ProductService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ProductController.class)
@Import({SecurityConfig.class, JwtFilter.class, CorsConfig.class})
class ProductControllerValidationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private ProductRepository productRepository;

    @MockBean
    private ProductService productService;

    @MockBean
    private JwtUtil jwtUtil;

    @MockBean
    private CustomUserDetailsService userDetailsService;

    private void mockAdminBearer() {
        UserDetails admin = new User(
                "admin@example.com",
                "hashed",
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
        when(jwtUtil.extractEmail("admin-jwt")).thenReturn("admin@example.com");
        when(userDetailsService.loadUserByUsername("admin@example.com")).thenReturn(admin);
        when(jwtUtil.validateToken("admin-jwt", admin)).thenReturn(true);
    }

    private Product validProduct() {
        return new Product(
                null,
                "Gold Ring",
                "Gold",
                "https://example.com/ring.jpg",
                5,
                22,
                8.5,
                12.0
        );
    }

    private void assertBadRequest(Runnable action) {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"weightInGrams\":5.0,\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":null,\"weightInGrams\":5.0,\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":-1,\"weightInGrams\":5.0,\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":null,\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":0,\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":-2.5,\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":\"NaN\",\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":\"Infinity\",\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":\"-Infinity\",\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":5.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":5.0,\"makingChargePercent\":null}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":5.0,\"makingChargePercent\":-0.1}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":5.0,\"makingChargePercent\":\"NaN\"}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":5.0,\"makingChargePercent\":\"Infinity\"}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":5.0,\"makingChargePercent\":\"-Infinity\"}",
            "{\"name\":\"\",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":5.0,\"makingChargePercent\":10.0}",
            "{\"name\":\"   \",\"category\":\"Gold\",\"stock\":5,\"weightInGrams\":5.0,\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"\",\"stock\":5,\"weightInGrams\":5.0,\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"   \",\"stock\":5,\"weightInGrams\":5.0,\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"purity\":0,\"weightInGrams\":5.0,\"makingChargePercent\":10.0}",
            "{\"name\":\"Ring\",\"category\":\"Gold\",\"stock\":5,\"purity\":25,\"weightInGrams\":5.0,\"makingChargePercent\":10.0}"
    })
    void postAndPutRejectInvalidProductsWith400(String jsonPayload) throws Exception {
        mockAdminBearer();

        mockMvc.perform(post("/api/products")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonPayload))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/products/1")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonPayload))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(productService);
        verifyNoInteractions(productRepository);
    }

    @Test
    void postValidProductReturns200AndDelegatesToService() throws Exception {
        mockAdminBearer();
        Product saved = new Product(10L, "Gold Ring", "Gold", null, 5, 22, 8.5, 12.0);
        when(productService.addProduct(any(Product.class))).thenReturn(saved);

        mockMvc.perform(post("/api/products")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Gold Ring\",\"category\":\"Gold\",\"stock\":5,\"purity\":22,\"weightInGrams\":8.5,\"makingChargePercent\":12.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(10))
                .andExpect(jsonPath("$.name").value("Gold Ring"))
                .andExpect(jsonPath("$.category").value("Gold"))
                .andExpect(jsonPath("$.stock").value(5))
                .andExpect(jsonPath("$.purity").value(22))
                .andExpect(jsonPath("$.weightInGrams").value(8.5))
                .andExpect(jsonPath("$.makingChargePercent").value(12.0));

        verify(productService).addProduct(any(Product.class));
        verify(productRepository, never()).save(any(Product.class));
    }

    @Test
    void postValidProductWithNullPurityReturns200() throws Exception {
        mockAdminBearer();
        Product saved = new Product(11L, "Gold Coin", "Gold", null, 3, null, 10.0, 0.0);
        when(productService.addProduct(any(Product.class))).thenReturn(saved);

        mockMvc.perform(post("/api/products")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Gold Coin\",\"category\":\"Gold\",\"stock\":3,\"weightInGrams\":10.0,\"makingChargePercent\":0.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(11))
                .andExpect(jsonPath("$.purity").doesNotExist());

        verify(productService).addProduct(any(Product.class));
    }

    @Test
    void putValidProductReturns200AndDelegatesToService() throws Exception {
        mockAdminBearer();
        Product updated = new Product(1L, "Updated Ring", "Gold", null, 8, 22, 6.0, 14.0);
        when(productService.updateProduct(eq(1L), any(Product.class))).thenReturn(updated);

        mockMvc.perform(put("/api/products/1")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Updated Ring\",\"category\":\"Gold\",\"stock\":8,\"purity\":22,\"weightInGrams\":6.0,\"makingChargePercent\":14.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.name").value("Updated Ring"))
                .andExpect(jsonPath("$.stock").value(8))
                .andExpect(jsonPath("$.weightInGrams").value(6.0))
                .andExpect(jsonPath("$.makingChargePercent").value(14.0));

        verify(productService).updateProduct(eq(1L), any(Product.class));
        verify(productRepository, never()).save(any(Product.class));
    }

    @Test
    void directControllerCallsRejectNullNegativeAndNonFiniteValuesWithoutNpe() {
        ProductRepository repo = mock(ProductRepository.class);
        ProductService service = mock(ProductService.class);
        ProductController controller = new ProductController(repo, service);

        assertBadRequest(() -> controller.addProduct(null));
        assertBadRequest(() -> controller.updateProduct(1L, null));

        Product nullStock = validProduct();
        nullStock.setStock(null);
        assertBadRequest(() -> controller.addProduct(nullStock));
        assertBadRequest(() -> controller.updateProduct(1L, nullStock));

        Product negativeStock = validProduct();
        negativeStock.setStock(-1);
        assertBadRequest(() -> controller.addProduct(negativeStock));
        assertBadRequest(() -> controller.updateProduct(1L, negativeStock));

        for (Double badWeight : new Double[]{null, 0.0, -3.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            Product p = validProduct();
            p.setWeightInGrams(badWeight);
            assertBadRequest(() -> controller.addProduct(p));
            assertBadRequest(() -> controller.updateProduct(1L, p));
        }

        for (Double badMaking : new Double[]{null, -0.5, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            Product p = validProduct();
            p.setMakingChargePercent(badMaking);
            assertBadRequest(() -> controller.addProduct(p));
            assertBadRequest(() -> controller.updateProduct(1L, p));
        }

        for (String blank : new String[]{null, "", "   "}) {
            Product badName = validProduct();
            badName.setName(blank);
            assertBadRequest(() -> controller.addProduct(badName));
            assertBadRequest(() -> controller.updateProduct(1L, badName));

            Product badCategory = validProduct();
            badCategory.setCategory(blank);
            assertBadRequest(() -> controller.addProduct(badCategory));
            assertBadRequest(() -> controller.updateProduct(1L, badCategory));
        }

        for (Integer badPurity : new Integer[]{-1, 0, 25}) {
            Product p = validProduct();
            p.setPurity(badPurity);
            assertBadRequest(() -> controller.addProduct(p));
            assertBadRequest(() -> controller.updateProduct(1L, p));
        }

        verifyNoInteractions(service);
        verifyNoInteractions(repo);
    }

    @Test
    void servicePreservesOptionalPurityAndRejectsOutOfRangePurity() {
        ProductRepository repo = mock(ProductRepository.class);
        ProductService service = new ProductService(repo);

        Product existing = new Product(1L, "Old", "Gold", null, 2, 22, 5.0, 10.0);
        when(repo.findById(1L)).thenReturn(Optional.of(existing));
        when(repo.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));

        Product createNullPurity = validProduct();
        createNullPurity.setId(99L);
        createNullPurity.setPurity(null);
        Product created = service.addProduct(createNullPurity);
        assertNull(created.getId());
        assertNull(created.getPurity());

        Product updateNullPurity = validProduct();
        updateNullPurity.setPurity(null);
        Product updated = service.updateProduct(1L, updateNullPurity);
        assertNull(updated.getPurity());

        Product tooHighPurity = validProduct();
        tooHighPurity.setPurity(25);
        assertBadRequest(() -> service.addProduct(tooHighPurity));
        assertBadRequest(() -> service.updateProduct(1L, tooHighPurity));

        Product zeroPurity = validProduct();
        zeroPurity.setPurity(0);
        assertBadRequest(() -> service.addProduct(zeroPurity));
        assertBadRequest(() -> service.updateProduct(1L, zeroPurity));
    }
}
