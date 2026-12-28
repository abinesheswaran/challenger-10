package com.challenger.urlshortener.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

// The cache is an optimization: if Redis is down, log it and let the caller fall back to the DB
@Component
public class UrlCache {

    private static final Logger log = LoggerFactory.getLogger(UrlCache.class);
    private static final String KEY_PREFIX = "url:";

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public UrlCache(StringRedisTemplate redis, @Value("${app.cache.ttl}") Duration ttl) {
        this.redis = redis;
        this.ttl = ttl;
    }

    public Optional<String> get(String code) {
        try {
            String longUrl = redis.opsForValue().get(KEY_PREFIX + code);
            if (longUrl != null) {
                log.info("🧠 [Memory]           HIT  {} -> {}", code, longUrl);
            } else {
                log.info("🧠 [Memory]           MISS {}", code);
            }
            return Optional.ofNullable(longUrl);
        } catch (Exception redisDown) {
            log.warn("🧠 [Memory]           Redis unavailable on get, falling back to DB: {}", redisDown.getMessage());
            return Optional.empty();
        }
    }

    public void put(String code, String longUrl) {
        try {
            redis.opsForValue().set(KEY_PREFIX + code, longUrl, ttl);
            log.info("🧠 [Memory]           remembered {} for {}", code, ttl);
        } catch (Exception redisDown) {
            log.warn("🧠 [Memory]           Redis unavailable on put: {}", redisDown.getMessage());
        }
    }

    public void evict(String code) {
        try {
            redis.delete(KEY_PREFIX + code);
            log.info("🧠 [Memory]           forgot {}", code);
        } catch (Exception redisDown) {
            log.warn("🧠 [Memory]           Redis unavailable on evict: {}", redisDown.getMessage());
        }
    }
}
