package com.example.demo.controller;

import com.example.demo.dto.ForgotPasswordRequest;
import com.example.demo.dto.ResetPasswordRequest;
import com.example.demo.service.PasswordResetService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/users")
public class PasswordResetController {

    private static final String FORGOT_RESPONSE_MESSAGE =
            "If an account exists for that email, a password reset link has been sent.";
    private static final String RESET_RESPONSE_MESSAGE =
            "Your password has been updated. You can now sign in.";

    private final PasswordResetService passwordResetService;

    public PasswordResetController(PasswordResetService passwordResetService) {
        this.passwordResetService = passwordResetService;
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String, String>> forgotPassword(
            @RequestBody(required = false) ForgotPasswordRequest request) {
        passwordResetService.requestPasswordReset(request == null ? null : request.getEmail());
        return ResponseEntity.ok(Map.of("message", FORGOT_RESPONSE_MESSAGE));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Map<String, String>> resetPassword(
            @RequestBody(required = false) ResetPasswordRequest request) {
        passwordResetService.resetPassword(
                request == null ? null : request.getToken(),
                request == null ? null : request.getNewPassword()
        );
        return ResponseEntity.ok(Map.of("message", RESET_RESPONSE_MESSAGE));
    }
}
