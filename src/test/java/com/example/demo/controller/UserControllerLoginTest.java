package com.example.demo.controller;

import com.example.demo.Security.JwtUtil;
import com.example.demo.dto.LoginRequest;
import com.example.demo.dto.LoginResponse;
import com.example.demo.model.User;
import com.example.demo.repository.UserRepository;
import com.example.demo.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserControllerLoginTest {

    @Test
    void loginAcceptsRolePrefixedDatabaseRole() {
        UserRepository repo = mock(UserRepository.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        UserService userService = mock(UserService.class);

        UserController controller = new UserController(repo, jwtUtil, encoder, userService);

        User admin = new User(1L, "Admin", "admin@example.com", "hashed", "ROLE_ADMIN");
        when(repo.findByEmail("admin@example.com")).thenReturn(Optional.of(admin));
        when(encoder.matches("Secret123!", "hashed")).thenReturn(true);
        when(jwtUtil.generateToken("admin@example.com")).thenReturn("signed-jwt");

        LoginRequest request = new LoginRequest();
        request.setEmail("admin@example.com");
        request.setPassword("Secret123!");
        request.setRole("ADMIN");

        ResponseEntity<LoginResponse> response = controller.login(request);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("signed-jwt", response.getBody().getToken());
    }
}
