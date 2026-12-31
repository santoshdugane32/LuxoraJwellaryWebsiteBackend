package com.example.demo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.demo.model.GoldRate;
import com.example.demo.controller.CatalogController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "REDIS_INTEGRATION_TEST", matches = "true")
class RedisCacheIntegrationTest {
    @Test
    void roundTripsGoldRateThroughRealRedis() {
        var connection = new LettuceConnectionFactory("localhost", 6379);
        connection.afterPropertiesSet();
        connection.start();
        var redis = new StringRedisTemplate(connection);
        String key = "integration:" + UUID.randomUUID();
        try {
            var cache = new SharedReadCache(redis, new ObjectMapper().findAndRegisterModules(), true);
            GoldRate rate = new GoldRate();
            rate.setSource("DOMESTIC");
            rate.setGold24k(12450.5);
            rate.setGold22k(11404.7);
            rate.setUpdatedAt(LocalDateTime.now());
            cache.put(key, rate, Duration.ofSeconds(15));
            GoldRate loaded = cache.get(key, GoldRate.class);
            assertNotNull(loaded);
            assertEquals(rate.getGold24k(), loaded.getGold24k());
            assertEquals(rate.getUpdatedAt(), loaded.getUpdatedAt());
            String pageKey = key + ":page";
            try {
                var item = new CatalogController.CatalogItem(1L, "Ring", "Gold", null, 3, 22, 2.0, 10.0, 25000L);
                var page = new CatalogController.CatalogPage(List.of(item), 0, 48, 1, 1);
                cache.put(pageKey, page, Duration.ofSeconds(15));
                assertEquals(page, cache.get(pageKey, CatalogController.CatalogPage.class));
            } finally {
                redis.delete("jwellary:v1:" + pageKey);
            }
        } finally {
            try { redis.delete("jwellary:v1:" + key); } finally { connection.destroy(); }
        }
    }
}
