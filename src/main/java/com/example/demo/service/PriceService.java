
package com.example.demo.service;

import com.example.demo.model.GoldRate;
import com.example.demo.model.Product;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Service
public class PriceService {

    public long calculatePrice(Product product, GoldRate rate) {
        if (product == null || rate == null) {
            throw new IllegalArgumentException(
                    "Product and gold rate are required"
            );
        }

        if (product.getWeightInGrams() == null
                || !Double.isFinite(product.getWeightInGrams())
                || product.getWeightInGrams() <= 0
                || product.getMakingChargePercent() == null
                || !Double.isFinite(product.getMakingChargePercent())
                || product.getMakingChargePercent() < 0
                || !Double.isFinite(rate.getGold24k())
                || rate.getGold24k() <= 0) {
            throw new IllegalArgumentException(
                    "Invalid product weight, making charges, or gold rate"
            );
        }

        BigDecimal goldRate = resolvePurityRate(product.getPurity(), rate);
        BigDecimal weight = BigDecimal.valueOf(
                product.getWeightInGrams()
        );
        BigDecimal makingPercent = BigDecimal.valueOf(
                product.getMakingChargePercent()
        );

        BigDecimal goldCost = goldRate.multiply(weight);

        BigDecimal makingCharge = goldCost
                .multiply(makingPercent)
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);

        BigDecimal subtotal = goldCost.add(makingCharge);

        BigDecimal gst = subtotal
                .multiply(new BigDecimal("0.03"));

        return subtotal.add(gst)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    private BigDecimal resolvePurityRate(Integer purity, GoldRate rate) {
        BigDecimal rate24k = BigDecimal.valueOf(rate.getGold24k());

        if (purity == null || purity == 24) {
            return rate24k;
        }

        if (purity < 1 || purity > 24) {
            throw new IllegalArgumentException(
                    "Unsupported gold purity: " + purity
            );
        }

        if (purity == 22 && Double.isFinite(rate.getGold22k()) && rate.getGold22k() > 0) {
            return BigDecimal.valueOf(rate.getGold22k());
        }

        return rate24k
                .multiply(BigDecimal.valueOf(purity))
                .divide(BigDecimal.valueOf(24), 8, RoundingMode.HALF_UP);
    }
}
