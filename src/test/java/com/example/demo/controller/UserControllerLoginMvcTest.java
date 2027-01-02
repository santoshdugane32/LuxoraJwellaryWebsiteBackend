package com.example.demo.controller;

import com.example.demo.Security.JwtFilter;
import com.example.demo.Security.JwtUtil;
import com.example.demo.config.CorsConfig;
import com.example.demo.config.PasswordConfig;
import com.example.demo.config.SecurityConfig;
import com.example.demo.model.User;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.CustomUserDetailsService;
import com.example.demo.service.UserService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = UserController.class)
@Import({SecurityConfig.class, JwtFilter.class, CorsConfig.class, PasswordConfig.class})
class UserControllerLoginMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockBean
    private UserRepository userRepository;

    @MockBean
    private JwtUtil jwtUtil;

    @MockBean
    private UserService userService;

    @MockBean
    private CustomUserDetailsService userDetailsService;

    @Test
    void loginDerivesRoleFromDatabaseWithoutClientRoleAndSupportsStaleBearerHeader() throws Exception {
        String userHash = passwordEncoder.encode("Secret123!");
        User customer = new User(1L, "Alice", "alice@example.com", userHash, "USER");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(customer));
        when(jwtUtil.generateToken("alice@example.com")).thenReturn("alice-jwt");

        String staleToken = Jwts.builder()
                .setSubject("alice@example.com")
                .setIssuedAt(new Date(System.currentTimeMillis() - 120_000L))
                .setExpiration(new Date(System.currentTimeMillis() - 60_000L))
                .signWith(
                        Keys.hmacShaKeyFor("test-only-hmac-key-not-for-production-123456".getBytes(StandardCharsets.UTF_8)),
                        SignatureAlgorithm.HS256)
                .compact();
        when(jwtUtil.extractEmail(staleToken)).thenThrow(new IllegalArgumentException("expired"));

        mockMvc.perform(post("/api/users/login")
                        .header("Authorization", "Bearer " + staleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"  ALICE@Example.com \",\"password\":\"Secret123!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value("alice-jwt"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.password").doesNotExist());

        String adminHash = passwordEncoder.encode("AdminPass123!");
        User admin = new User(2L, "Admin", "admin@example.com", adminHash, "ROLE_ADMIN");
        when(userRepository.findByEmail("admin@example.com")).thenReturn(Optional.of(admin));
        when(jwtUtil.generateToken("admin@example.com")).thenReturn("admin-jwt");

        mockMvc.perform(post("/api/users/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"admin@example.com\",\"password\":\"AdminPass123!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value("admin-jwt"))
                .andExpect(jsonPath("$.role").value("ROLE_ADMIN"))
                .andExpect(jsonPath("$.password").doesNotExist());
    }

    @Test
    void loginIgnoresClientSuppliedRoleAndFailsClosedForMissingDatabaseRole() throws Exception {
        String userHash = passwordEncoder.encode("Secret123!");
        User customer = new User(1L, "Alice", "alice@example.com", userHash, "USER");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(customer));
        when(jwtUtil.generateToken("alice@example.com")).thenReturn("alice-jwt");

        mockMvc.perform(post("/api/users/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"Secret123!\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value("alice-jwt"))
                .andExpect(jsonPath("$.role").value("USER"));

        String noRoleHash = passwordEncoder.encode("NoRole123!");
        User noRole = new User(3L, "Broken", "broken@example.com", noRoleHash, "   ");
        when(userRepository.findByEmail("broken@example.com")).thenReturn(Optional.of(noRole));

        mockMvc.perform(post("/api/users/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"broken@example.com\",\"password\":\"NoRole123!\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void loginEnforces400ForMissingFieldsAnd401ForInvalidCredentials() throws Exception {
        String userHash = passwordEncoder.encode("Secret123!");
        User customer = new User(1L, "Alice", "alice@example.com", userHash, "USER");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(customer));
        when(userRepository.findByEmail("missing@example.com")).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/users/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"   \",\"password\":\"Secret123!\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/users/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/users/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"missing@example.com\",\"password\":\"Secret123!\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/users/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"WrongPass!\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void doubledApiPrefixAndTrailingSlashDoNotBypassSecurity() throws Exception {
        mockMvc.perform(post("/api/api/users/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"Secret123!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Authentication required"));

        mockMvc.perform(post("/api/users/login/")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"Secret123!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Authentication required"));
    }
}
