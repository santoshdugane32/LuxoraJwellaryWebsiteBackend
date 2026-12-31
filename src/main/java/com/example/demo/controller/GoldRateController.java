package com.example.demo.controller;

import com.example.demo.model.GoldRate;
import com.example.demo.service.GoldRateService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class GoldRateController {

    private final GoldRateService goldRateService;

    public GoldRateController(GoldRateService goldRateService) {
        this.goldRateService = goldRateService;
    }

    // Return the latest saved gold rate.
    // Fast response: does not force a GoldAPI request.
    @GetMapping("/gold-rate")
    public GoldRate getRate() {
        return goldRateService.getPricingRate();
    }

    public record DomesticRateRequest(double gold24k, double gold22k, String benchmark, java.time.Instant publishedAt) {}

    @PostMapping("/gold-rate/domestic")
    @PreAuthorize("hasRole('ADMIN')")
    public GoldRate saveDomesticRate(@RequestBody DomesticRateRequest request) {
        if (request.publishedAt() == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Publication time is required");
        }
        return goldRateService.saveDomesticRate(request.gold24k(), request.gold22k(), request.benchmark(),
                java.time.LocalDateTime.ofInstant(request.publishedAt(), java.time.ZoneId.systemDefault()));
    }

    // Fetch a fresh rate and save it to PostgreSQL.
    // Only administrators can trigger this operation.
    @PostMapping("/gold-rate/refresh")
    @PreAuthorize("hasRole('ADMIN')")
    public GoldRate refreshRate() {
        return goldRateService.updateGoldRate();
    }
}
