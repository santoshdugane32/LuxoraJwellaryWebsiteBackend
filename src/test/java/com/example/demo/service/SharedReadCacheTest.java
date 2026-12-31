package com.example.demo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.*;

class SharedReadCacheTest {
    @Test
    void redisFailureFallsBackWithoutRepeatedConnectionAttempts() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("offline"));
        SharedReadCache cache = new SharedReadCache(redis, new ObjectMapper(), true);
        assertNull(cache.get("test", String.class));
        assertNull(cache.get("test", String.class));
        cache.put("test", "value", Duration.ofSeconds(10));
        verify(redis, times(1)).opsForValue();
    }

    @Test
    void disabledCacheDoesNotConnect() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SharedReadCache cache = new SharedReadCache(redis, new ObjectMapper(), false);
        assertNull(cache.get("test", String.class));
        cache.put("test", "value", Duration.ofSeconds(10));
        verifyNoInteractions(redis);
    }
}
