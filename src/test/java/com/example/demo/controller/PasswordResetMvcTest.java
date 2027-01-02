package com.example.demo.controller;

import com.example.demo.Security.JwtFilter;
import com.example.demo.Security.JwtUtil;
import com.example.demo.config.CorsConfig;
import com.example.demo.config.SecurityConfig;
import com.example.demo.service.CustomUserDetailsService;
import com.example.demo.service.PasswordResetService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PasswordResetController.class)
@Import({SecurityConfig.class, JwtFilter.class, CorsConfig.class})
class PasswordResetMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private PasswordResetService passwordResetService;

    @MockBean
    private JwtUtil jwtUtil;

    @MockBean
    private CustomUserDetailsService userDetailsService;

    @Test
    void postForgotAndResetArePublicEvenWithStaleBearerToken() throws Exception {
        when(jwtUtil.extractEmail("stale-jwt")).thenThrow(new IllegalArgumentException("expired"));

        mockMvc.perform(post("/api/users/forgot-password")
                        .header("Authorization", "Bearer stale-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(
                        "If an account exists for that email, a password reset link has been sent."));

        mockMvc.perform(post("/api/users/reset-password")
                        .header("Authorization", "Bearer stale-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"raw-token\",\"newPassword\":\"NewStrongPass123!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(
                        "Your password has been updated. You can now sign in."));

        verify(passwordResetService).requestPasswordReset("alice@example.com");
        verify(passwordResetService).resetPassword("raw-token", "NewStrongPass123!");
    }

    @Test
    void getForgotAndResetRemainProtected() throws Exception {
        mockMvc.perform(get("/api/users/forgot-password"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/users/reset-password"))
                .andExpect(status().isUnauthorized());
    }
}
