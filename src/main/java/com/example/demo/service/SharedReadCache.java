package com.example.demo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/** Best-effort cache. Database reads remain authoritative if Redis is unavailable. */
@Service
public class SharedReadCache {
    private static final Logger log = LoggerFactory.getLogger(SharedReadCache.class);
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final boolean enabled;
    private final AtomicLong retryAfter = new AtomicLong();
    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();
    private final LongAdder failures = new LongAdder();
    private final AtomicLong nextReport = new AtomicLong();

    public SharedReadCache(StringRedisTemplate redis, ObjectMapper mapper,
                           @Value("${app.redis-cache.enabled:true}") boolean enabled) {
        this.redis = redis;
        this.mapper = mapper;
        this.enabled = enabled;
    }

    public <T> T get(String key, Class<T> type) {
        if (!available()) return null;
        reportStatistics();
        try {
            String value = redis.opsForValue().get("jwellary:v1:" + key);
            if (value == null) {
                misses.increment();
                return null;
            }
            T result = mapper.readValue(value, type);
            hits.increment();
            return result;
        } catch (Exception ex) {
            failed(ex);
            return null;
        }
    }

    public void put(String key, Object value, Duration ttl) {
        if (!available() || value == null) return;
        try {
            redis.opsForValue().set("jwellary:v1:" + key, mapper.writeValueAsString(value), ttl);
        } catch (Exception ex) { failed(ex); }
    }

    private boolean available() { return enabled && System.currentTimeMillis() >= retryAfter.get(); }

    private void failed(Exception ex) {
        failures.increment();
        long now = System.currentTimeMillis();
        if (retryAfter.getAndSet(now + 10000) <= now) {
            log.warn("Redis cache unavailable; using database/local cache ({})", ex.getClass().getSimpleName());
        }
    }

    public CacheStatistics statistics() {
        return new CacheStatistics(hits.sum(), misses.sum(), failures.sum());
    }

    private void reportStatistics() {
        long now = System.currentTimeMillis();
        long next = nextReport.get();
        if (now >= next && nextReport.compareAndSet(next, now + 60000)) {
            CacheStatistics stats = statistics();
            log.info("Redis cache totals hits={} misses={} failures={}",
                    stats.hits(), stats.misses(), stats.failures());
        }
    }

    public record CacheStatistics(long hits, long misses, long failures) {}
}
