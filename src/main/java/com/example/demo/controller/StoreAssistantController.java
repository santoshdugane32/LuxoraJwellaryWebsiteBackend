package com.example.demo.controller;

import com.example.demo.service.StoreAssistantService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.Locale;

@RestController
public class StoreAssistantController {
    private final StoreAssistantService assistant;
    public StoreAssistantController(StoreAssistantService assistant) { this.assistant = assistant; }
    public record Question(String question, String previousQuestion) {}

    @GetMapping("/api/products/assistant")
    public ResponseEntity<StoreAssistantService.Reply> publicQuestion(@RequestParam String question,
            @RequestParam(required = false) String previousQuestion) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(assistant.answer(question, null, previousQuestion));
    }

    @PostMapping("/api/assistant/chat")
    public ResponseEntity<StoreAssistantService.Reply> accountQuestion(@RequestBody Question question, Authentication auth) {
        String email = auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken
                ? null : auth.getName().trim().toLowerCase(Locale.ROOT);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(assistant.answer(
                question == null ? null : question.question(), email, question == null ? null : question.previousQuestion()));
    }
}
