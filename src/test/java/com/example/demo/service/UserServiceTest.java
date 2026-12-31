package com.example.demo.service;

import com.example.demo.model.User;
import com.example.demo.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserServiceTest {

    @Test
    void registerIgnoresClientSuppliedIdAndRoleAndCreatesFreshUser() {
        UserRepository repo = mock(UserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        UserService service = new UserService(repo, encoder);

        User malicious = new User();
        malicious.setId(1L); // attempt to overwrite ADMIN row 1
        malicious.setName("  Alice  ");
        malicious.setEmail("  ALICE@Example.com ");
        malicious.setPassword("StrongPass123!");
        malicious.setRole("ADMIN");

        when(repo.findByEmail("alice@example.com")).thenReturn(Optional.empty());
        when(encoder.encode("StrongPass123!")).thenReturn("hashed-pw");
        when(repo.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        User saved = service.register(malicious);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(repo).save(captor.capture());
        User persisted = captor.getValue();

        assertNotSame(malicious, persisted);
        assertNull(persisted.getId());
        assertEquals("Alice", persisted.getName());
        assertEquals("alice@example.com", persisted.getEmail());
        assertEquals("hashed-pw", persisted.getPassword());
        assertEquals("USER", persisted.getRole());
        assertEquals("USER", saved.getRole());
    }

    @Test
    void registerRejectsShortPasswordAndInvalidEmail() {
        UserRepository repo = mock(UserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        UserService service = new UserService(repo, encoder);

        User shortPw = new User(null, "Bob", "bob@example.com", "1234567", null);
        ResponseStatusException pwEx = assertThrows(ResponseStatusException.class, () -> service.register(shortPw));
        assertEquals(HttpStatus.BAD_REQUEST, pwEx.getStatusCode());

        User badEmail = new User(null, "Bob", "not-an-email", "ValidPass123", null);
        ResponseStatusException emailEx = assertThrows(ResponseStatusException.class, () -> service.register(badEmail));
        assertEquals(HttpStatus.BAD_REQUEST, emailEx.getStatusCode());
    }

    @Test
    void registerMapsConcurrentUniqueViolationToConflict() {
        UserRepository repo = mock(UserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        UserService service = new UserService(repo, encoder);

        User user = new User(null, "Eve", "eve@example.com", "StrongPass123!", null);
        when(repo.findByEmail("eve@example.com")).thenReturn(Optional.empty());
        when(encoder.encode(any())).thenReturn("hashed");
        when(repo.save(any(User.class))).thenThrow(new DataIntegrityViolationException("uk_users_email"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.register(user));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }
}
