package com.challenger.urlshortener.service;

import com.challenger.urlshortener.repository.UrlRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * 👨‍✈️ PILOT: the "business logic" layer. Decides HOW things are done.
 *   - how a short code is generated
 *   - (later) rules: validate URL, expiry, caching in Redis, sending Kafka events...
 *
 * It knows nothing about HTTP (no JSON, no status codes) -> easy to test and reuse.
 */
@Service
public class UrlService {

    private static final Logger log = LoggerFactory.getLogger(UrlService.class);

    private final UrlRepository repository;

    /**
     * CONSTRUCTOR INJECTION (Dependency Injection):
     *   We never write "new InMemoryUrlRepository()".
     *   Spring sees this constructor needs a UrlRepository, finds the bean, and passes it in.
     */
    public UrlService(UrlRepository repository) {
        this.repository = repository;
        log.info("🏗️ [Spring startup]   built UrlService, injected {}", repository.getClass().getSimpleName());
    }

    /** Creates a short code for the URL and stores it. Returns the code. */
    public String shorten(String longUrl) {
        // Simple code: first 6 chars of a random UUID. (Collisions possible, fine for now.)
        String code = UUID.randomUUID().toString().substring(0, 6);
        log.info("👨‍✈️ [Pilot]            generated code {}", code);
        repository.save(code, longUrl);
        return code;
    }

    /** Finds the long URL for a code (empty if unknown). */
    public Optional<String> resolve(String code) {
        log.info("👨‍✈️ [Pilot]            resolving {}", code);
        return repository.findByCode(code);
    }
}
