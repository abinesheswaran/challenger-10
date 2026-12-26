package com.challenger.urlshortener.repository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 🧳 CARGO HOLD (Postgres version). Implements the SAME interface as InMemoryUrlRepository,
 * so UrlService doesn't change at all.
 *
 * It just delegates to the Spring Data repository:
 *   UrlService -> PostgresUrlRepository -> ShortUrlJpaRepository -> Hibernate -> HikariCP -> Postgres
 */
@Repository
public class PostgresUrlRepository implements UrlRepository {

    private static final Logger log = LoggerFactory.getLogger(PostgresUrlRepository.class);

    private final ShortUrlJpaRepository jpa;

    public PostgresUrlRepository(ShortUrlJpaRepository jpa) {
        this.jpa = jpa;
        // getClass() shows the class Spring GENERATED for our interface (a proxy)
        log.info("🏗️ [Spring startup]   built PostgresUrlRepository, injected {}", jpa.getClass().getSimpleName());
    }

    @Override
    public void save(String code, String longUrl) {
        log.info("🧳 [Cargo hold]       saving {} to Postgres", code);
        jpa.save(new ShortUrl(code, longUrl));   // Hibernate turns this into INSERT
    }

    @Override
    public Optional<String> findByCode(String code) {
        log.info("🧳 [Cargo hold]       looking up {} in Postgres", code);
        return jpa.findByCode(code)              // Hibernate turns this into SELECT
                .map(ShortUrl::getLongUrl);       // entity -> just the URL string
    }
}
