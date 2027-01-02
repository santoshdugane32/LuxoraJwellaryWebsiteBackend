package com.example.demo.controller;

import com.example.demo.Security.JwtFilter;
import com.example.demo.Security.JwtUtil;
import com.example.demo.config.CorsConfig;
import com.example.demo.config.SecurityConfig;
import com.example.demo.dto.ProductImageMetadata;
import com.example.demo.service.CustomUserDetailsService;
import com.example.demo.service.ProductImageService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {ProductImageController.class, AdminProductImageController.class})
@Import({SecurityConfig.class, JwtFilter.class, CorsConfig.class})
class ProductImageControllerMvcTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private ProductImageService imageService;

    @MockBean
    private JwtUtil jwtUtil;

    @MockBean
    private CustomUserDetailsService userDetailsService;

    private void mockRole(String token, String email, String role) {
        UserDetails details = new User(email, "hashed", List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        when(jwtUtil.extractEmail(token)).thenReturn(email);
        when(userDetailsService.loadUserByUsername(email)).thenReturn(details);
        when(jwtUtil.validateToken(token, details)).thenReturn(true);
    }

    @Test
    void galleryMetadataAndBinaryEndpointsReturnHeadersAndHandle304() throws Exception {
        byte[] sampleBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4, 5, 6, 7, 8};
        var meta = ProductImageMetadata.fromProjection(
                10L, 1L, "image/jpeg", "ring.jpg", "Gold ring", 0, true, sampleBytes.length, "abc123", Instant.EPOCH
        );
        when(imageService.getProductGallery(1L)).thenReturn(List.of(meta));
        when(imageService.getImageBinary(1L, 10L, false))
                .thenReturn(new ProductImageService.ProductImageBinary(sampleBytes, "image/jpeg", "abc123", "ring.jpg", "\"abc123\""));

        mvc.perform(get("/api/products/1/images"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(10))
                .andExpect(jsonPath("$[0].url").value("/api/products/1/images/10"))
                .andExpect(jsonPath("$[0].imageData").doesNotExist());

        mvc.perform(get("/api/products/1/images/10"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/jpeg"))
                .andExpect(content().bytes(sampleBytes))
                .andExpect(header().string(HttpHeaders.ETAG, "\"abc123\""))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        mvc.perform(get("/api/products/1/images/10")
                        .header(HttpHeaders.IF_NONE_MATCH, "\"abc123\""))
                .andExpect(status().isNotModified())
                .andExpect(header().string(HttpHeaders.ETAG, "\"abc123\""));

        mvc.perform(get("/api/products/invalid/images"))
                .andExpect(status().isNotFound());
    }

    @Test
    void writeAndAdminEndpointsEnforceAdminRole() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "ring.jpg", "image/jpeg", new byte[]{1, 2, 3});

        // Unauthenticated -> 401
        mvc.perform(multipart("/api/products/1/images").file(file)).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/products/1/images/10/primary")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/products/1/images/reorder")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"imageIds\":[10]}")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/products/1/images/10")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/product-images/stats")).andExpect(status().isUnauthorized());

        // USER -> 403
        mockRole("user-jwt", "user@example.com", "USER");
        mvc.perform(multipart("/api/products/1/images").file(file).header("Authorization", "Bearer user-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/products/1/images/10").header("Authorization", "Bearer user-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/product-images/stats").header("Authorization", "Bearer user-jwt"))
                .andExpect(status().isForbidden());

        // ADMIN -> succeeds
        mockRole("admin-jwt", "admin@example.com", "ADMIN");
        var meta = ProductImageMetadata.fromProjection(
                10L, 1L, "image/jpeg", "ring.jpg", "Gold ring", 0, true, 3, "deadbeef", Instant.EPOCH
        );
        when(imageService.uploadImage(eq(1L), any(), any(), any(), any())).thenReturn(meta);
        when(imageService.setPrimaryImage(1L, 10L)).thenReturn(meta);
        when(imageService.reorderImages(1L, List.of(10L))).thenReturn(List.of(meta));
        when(imageService.getStorageStats()).thenReturn(
                new ProductImageService.StorageStats(1, 3, 1, 1, 0, List.of())
        );

        mvc.perform(multipart("/api/products/1/images").file(file).header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(10));
        mvc.perform(put("/api/products/1/images/10/primary").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk());
        mvc.perform(put("/api/products/1/images/reorder")
                .header("Authorization", "Bearer admin-jwt")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"imageIds\":[10]}"))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/products/1/images/10").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/admin/product-images/stats").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalImages").value(1));

        verify(imageService).deleteImage(1L, 10L);
    }
}
