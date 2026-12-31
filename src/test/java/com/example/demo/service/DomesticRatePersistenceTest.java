package com.example.demo.service;

import com.example.demo.model.GoldRate;
import com.example.demo.model.Product;
import com.example.demo.repository.GoldRateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@Import(GoldRateService.class)
class DomesticRatePersistenceTest {
    @Autowired GoldRateRepository rates;
    @Autowired GoldRateService service;

    @Test
    void domesticRateDrivesPricingEvenWhenNewerSpotExists() {
        GoldRate spot = new GoldRate();
        spot.setSource("GOLDAPI_SPOT");
        spot.setGold24k(10821);
        spot.setGold22k(9919);
        spot.setUpdatedAt(LocalDateTime.now());
        rates.saveAndFlush(spot);
        assertThrows(ResponseStatusException.class, service::getPricingRate);

        service.saveDomesticRate(12450.5, 11404.7, "Test domestic benchmark", LocalDateTime.now().minusHours(1));
        GoldRate laterSpot = new GoldRate();
        laterSpot.setSource("GOLDAPI_SPOT");
        laterSpot.setGold24k(10900);
        laterSpot.setGold22k(9992);
        laterSpot.setUpdatedAt(LocalDateTime.now());
        rates.saveAndFlush(laterSpot);

        GoldRate domestic = new GoldRateService(rates).getPricingRate();
        assertEquals("DOMESTIC", domestic.getSource());
        assertEquals(12450.5, domestic.getGold24k());
        Product product = new Product(1L, "Ring", "Gold", null, 1, 22, 1.0, 0.0);
        assertEquals(11747L, new PriceService().calculatePrice(product, domestic));
    }
}
