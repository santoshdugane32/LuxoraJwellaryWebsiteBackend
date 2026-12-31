package com.example.demo.service;

import com.example.demo.model.GoldRate;
import com.example.demo.model.Product;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PriceServiceTest {

    private final PriceService priceService = new PriceService();

    private GoldRate sampleRate(double gold24k, double gold22k) {
        GoldRate rate = new GoldRate();
        rate.setGold24k(gold24k);
        rate.setGold22k(gold22k);
        return rate;
    }

    private Product sampleProduct(Integer purity, Double weight, Double makingPercent) {
        Product product = new Product();
        product.setPurity(purity);
        product.setWeightInGrams(weight);
        product.setMakingChargePercent(makingPercent);
        return product;
    }

    @Test
    void calculates24kPriceWithMakingAndGst() {
        // 10g * 10000 = 100000; making 10% = 10000; subtotal = 110000; GST 3% = 3300; total = 113300
        long price = priceService.calculatePrice(
                sampleProduct(24, 10.0, 10.0),
                sampleRate(10000, 9167)
        );
        assertEquals(113300L, price);
    }

    @Test
    void calculates22kPriceUsingGold22kRate() {
        // 10g * 9000 = 90000; making 10% = 9000; subtotal = 99000; GST 3% = 2970; total = 101970
        long price = priceService.calculatePrice(
                sampleProduct(22, 10.0, 10.0),
                sampleRate(10000, 9000)
        );
        assertEquals(101970L, price);
    }

    @Test
    void calculates22kFallbackFrom24kWhenGold22kMissing() {
        // 22/24 * 12000 = 11000; 10g = 110000; making 0%; GST 3% = 3300; total = 113300
        long price = priceService.calculatePrice(
                sampleProduct(22, 10.0, 0.0),
                sampleRate(12000, 0)
        );
        assertEquals(113300L, price);
    }

    @Test
    void calculates18kPriceUsingPurityRatio() {
        // 18/24 * 12000 = 9000; 10g = 90000; making 0%; GST 3% = 2700; total = 92700
        long price = priceService.calculatePrice(
                sampleProduct(18, 10.0, 0.0),
                sampleRate(12000, 11000)
        );
        assertEquals(92700L, price);
    }

    @Test
    void treatsNullPurityAs24k() {
        long price = priceService.calculatePrice(
                sampleProduct(null, 10.0, 0.0),
                sampleRate(10000, 9167)
        );
        assertEquals(103000L, price);
    }

    @Test
    void rejectsUnsupportedPurityAndNonFiniteValues() {
        assertThrows(IllegalArgumentException.class, () ->
                priceService.calculatePrice(sampleProduct(25, 10.0, 5.0), sampleRate(10000, 9167)));
        assertThrows(IllegalArgumentException.class, () ->
                priceService.calculatePrice(sampleProduct(0, 10.0, 5.0), sampleRate(10000, 9167)));
        assertThrows(IllegalArgumentException.class, () ->
                priceService.calculatePrice(sampleProduct(22, Double.NaN, 5.0), sampleRate(10000, 9167)));
        assertThrows(IllegalArgumentException.class, () ->
                priceService.calculatePrice(sampleProduct(22, 10.0, Double.POSITIVE_INFINITY), sampleRate(10000, 9167)));
        assertThrows(IllegalArgumentException.class, () ->
                priceService.calculatePrice(sampleProduct(22, 10.0, 5.0), sampleRate(Double.NaN, 0)));
    }
}
