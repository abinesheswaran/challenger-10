package com.challenger.urlshortener.repository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class PostgresUrlRepository implements UrlRepository {

    private static final Logger log = LoggerFactory.getLogger(PostgresUrlRepository.class);

    private final ShortUrlJpaRepository jpa;

    public PostgresUrlRepository(ShortUrlJpaRepository jpa) {
        this.jpa = jpa;
        log.info("🏗️ [Spring startup]   built PostgresUrlRepository, injected {}", jpa.getClass().getSimpleName());
    }

    @Override
    public void save(String code, String longUrl) {
        log.info("🧳 [Cargo hold]       saving {} to Postgres", code);
        jpa.save(new ShortUrl(code, longUrl));
    }

    @Override
    public Optional<String> findByCode(String code) {
        log.info("🧳 [Cargo hold]       looking up {} in Postgres", code);
        return jpa.findByCode(code).map(ShortUrl::getLongUrl);
    }
}
