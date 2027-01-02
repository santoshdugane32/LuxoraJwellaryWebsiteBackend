package com.example.demo.service;

import com.example.demo.model.PasswordResetToken;
import com.example.demo.model.User;
import com.example.demo.repository.PasswordResetTokenRepository;
import com.example.demo.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailSendException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PasswordResetServiceTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final PasswordResetTokenRepository tokenRepository = mock(PasswordResetTokenRepository.class);
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final PasswordResetEmailService emailService = mock(PasswordResetEmailService.class);
    private final PasswordResetService service = new PasswordResetService(
            userRepository, tokenRepository, passwordEncoder, emailService, 30
    );

    @Test
    void unconfiguredEmailReturns503BeforeQueryingUsers() {
        when(emailService.isConfigured()).thenReturn(false);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.requestPasswordReset("alice@example.com")
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
        verifyNoInteractions(userRepository, tokenRepository);
    }

    @Test
    void unknownEmailReturnsSilentlyWithoutCreatingTokenOrSendingEmail() {
        when(emailService.isConfigured()).thenReturn(true);
        when(userRepository.findByEmail("missing@example.com")).thenReturn(Optional.empty());

        service.requestPasswordReset("  Missing@Example.com ");

        verifyNoInteractions(tokenRepository);
        verify(emailService, never()).sendResetEmail(any(), any());
    }

    @Test
    void validEmailStoresOnlyTokenHashAndSendsRawToken() {
        when(emailService.isConfigured()).thenReturn(true);
        User user = new User(7L, "Alice", "alice@example.com", "old-hash", "USER");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(tokenRepository.existsByUserIdAndCreatedAtAfter(eq(7L), any(Instant.class))).thenReturn(false);
        when(tokenRepository.save(any(PasswordResetToken.class))).thenAnswer(inv -> inv.getArgument(0));

        service.requestPasswordReset("alice@example.com");

        ArgumentCaptor<PasswordResetToken> savedCaptor = ArgumentCaptor.forClass(PasswordResetToken.class);
        ArgumentCaptor<String> rawTokenCaptor = ArgumentCaptor.forClass(String.class);
        verify(tokenRepository).invalidateActiveTokensForUser(eq(7L), any(Instant.class));
        verify(tokenRepository).save(savedCaptor.capture());
        verify(emailService).sendResetEmail(eq("alice@example.com"), rawTokenCaptor.capture());

        String rawToken = rawTokenCaptor.getValue();
        PasswordResetToken saved = savedCaptor.getValue();
        assertNotEquals(rawToken, saved.getTokenHash());
        assertEquals(PasswordResetService.sha256Hex(rawToken), saved.getTokenHash());
        assertEquals(7L, saved.getUserId());
        assertNull(saved.getUsedAt());
        assertTrue(saved.getExpiresAt().isAfter(saved.getCreatedAt()));
    }

    @Test
    void cooldownSkipsDuplicateSend() {
        when(emailService.isConfigured()).thenReturn(true);
        User user = new User(7L, "Alice", "alice@example.com", "old-hash", "USER");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(tokenRepository.existsByUserIdAndCreatedAtAfter(eq(7L), any(Instant.class))).thenReturn(true);

        service.requestPasswordReset("alice@example.com");

        verify(tokenRepository, never()).save(any());
        verify(emailService, never()).sendResetEmail(any(), any());
    }

    @Test
    void mailFailureDeletesUnsentTokenAndDoesNotThrow() {
        when(emailService.isConfigured()).thenReturn(true);
        User user = new User(7L, "Alice", "alice@example.com", "old-hash", "USER");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(tokenRepository.existsByUserIdAndCreatedAtAfter(eq(7L), any(Instant.class))).thenReturn(false);
        when(tokenRepository.save(any(PasswordResetToken.class))).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new MailSendException("smtp down")).when(emailService).sendResetEmail(any(), any());

        assertDoesNotThrow(() -> service.requestPasswordReset("alice@example.com"));
        verify(tokenRepository).delete(any(PasswordResetToken.class));
    }

    @Test
    void resetPasswordUpdatesBcryptHashMarksTokenUsedAndInvalidatesOthers() {
        String rawToken = "valid-raw-token-value";
        String hash = PasswordResetService.sha256Hex(rawToken);
        PasswordResetToken stored = new PasswordResetToken();
        stored.setId(5L);
        stored.setUserId(7L);
        stored.setTokenHash(hash);
        stored.setCreatedAt(Instant.now().minusSeconds(60));
        stored.setExpiresAt(Instant.now().plusSeconds(600));

        User user = new User(7L, "Alice", "alice@example.com", passwordEncoder.encode("OldPass123!"), "USER");
        when(tokenRepository.findByTokenHashForUpdate(hash)).thenReturn(Optional.of(stored));
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));

        service.resetPassword(rawToken, "NewStrongPass123!");

        assertTrue(passwordEncoder.matches("NewStrongPass123!", user.getPassword()));
        assertFalse(passwordEncoder.matches("OldPass123!", user.getPassword()));
        assertNotNull(stored.getUsedAt());
        verify(userRepository).save(user);
        verify(tokenRepository).save(stored);
        verify(tokenRepository).invalidateActiveTokensForUser(eq(7L), any(Instant.class));
    }

    @Test
    void resetPasswordRejectsExpiredUsedAndInvalidTokensAndWeakPasswords() {
        String rawToken = "expired-token";
        String hash = PasswordResetService.sha256Hex(rawToken);
        PasswordResetToken expired = new PasswordResetToken();
        expired.setUserId(7L);
        expired.setTokenHash(hash);
        expired.setExpiresAt(Instant.now().minusSeconds(5));
        when(tokenRepository.findByTokenHashForUpdate(hash)).thenReturn(Optional.of(expired));

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(
                ResponseStatusException.class,
                () -> service.resetPassword(rawToken, "NewStrongPass123!")
        ).getStatusCode());

        PasswordResetToken used = new PasswordResetToken();
        used.setUserId(7L);
        used.setTokenHash(PasswordResetService.sha256Hex("used-token"));
        used.setExpiresAt(Instant.now().plusSeconds(600));
        used.setUsedAt(Instant.now().minusSeconds(10));
        when(tokenRepository.findByTokenHashForUpdate(used.getTokenHash())).thenReturn(Optional.of(used));

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(
                ResponseStatusException.class,
                () -> service.resetPassword("used-token", "NewStrongPass123!")
        ).getStatusCode());

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(
                ResponseStatusException.class,
                () -> service.resetPassword("valid-token", "short")
        ).getStatusCode());

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(
                ResponseStatusException.class,
                () -> service.resetPassword("valid-token", "é".repeat(37))
        ).getStatusCode());

        verify(userRepository, never()).save(any());
    }
}
