package com.challenger.urlshortener.repository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 🧳 CARGO HOLD (in-memory version). Data is lost on restart; Postgres comes next.
 *
 * @Repository = "Spring, create ONE object of this class and manage it" (a bean).
 *               (Same as @Component, the name just says "this is the storage layer".)
 *
 * @Profile("memory") = only created when you run with the "memory" profile:
 *     ./mvnw spring-boot:run -Dspring-boot.run.profiles=memory
 * Otherwise PostgresUrlRepository is used.
 * (Two beans of the same interface active together = Spring wouldn't know which one to inject!)
 */
@Profile("memory")
@Repository
public class InMemoryUrlRepository implements UrlRepository {

    private static final Logger log = LoggerFactory.getLogger(InMemoryUrlRepository.class);

    // ConcurrentHashMap: many Tomcat threads (escorts) use this ONE object at the same time.
    private final Map<String, String> store = new ConcurrentHashMap<>();

    public InMemoryUrlRepository() {
        log.info("🏗️ [Spring startup]   built InMemoryUrlRepository");
    }

    @Override
    public void save(String code, String longUrl) {
        store.put(code, longUrl);
        log.info("🧳 [Cargo hold]       stored {} -> {}", code, longUrl);
    }

    @Override
    public Optional<String> findByCode(String code) {
        Optional<String> result = Optional.ofNullable(store.get(code));
        log.info("🧳 [Cargo hold]       lookup {} -> {}", code, result.orElse("(nothing)"));
        return result;
    }
}
