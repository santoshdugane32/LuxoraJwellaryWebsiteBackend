package com.example.demo.controller;

import com.example.demo.service.StoreAssistantService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.Map;

@RestController
public class StoreAssistantController {
    private final StoreAssistantService assistant;
    public StoreAssistantController(StoreAssistantService assistant) { this.assistant = assistant; }
    public record Question(String question, String previousQuestion) {}

    @GetMapping("/api/products/assistant")
    public ResponseEntity<StoreAssistantService.Reply> publicQuestion(
            @RequestParam(required = false) String question,
            @RequestParam(required = false) String previousQuestion) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(assistant.answer(question, null, previousQuestion));
    }

    @PostMapping("/api/assistant/chat")
    public ResponseEntity<StoreAssistantService.Reply> accountQuestion(
            @RequestBody(required = false) Question question, Authentication auth) {
        String email = auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken
                ? null : auth.getName().trim().toLowerCase(Locale.ROOT);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(assistant.answer(
                question == null ? null : question.question(), email, question == null ? null : question.previousQuestion()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleStatusException(ResponseStatusException ex) {
        int code = ex.getStatusCode().value();
        HttpStatus resolved = HttpStatus.resolve(code);
        String error = resolved != null ? resolved.getReasonPhrase() : "Error";
        String message = ex.getReason() != null && !ex.getReason().isBlank() ? ex.getReason() : error;
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of(
                "status", code,
                "error", error,
                "message", message
        ));
    }
}
