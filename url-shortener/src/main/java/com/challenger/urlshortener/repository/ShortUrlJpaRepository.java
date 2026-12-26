package com.challenger.urlshortener.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * 🪄 SPRING DATA MAGIC: just an interface, NO implementation written by us.
 *
 * At startup Spring generates a class for it:
 *   - JpaRepository gives us save(), findById(), findAll(), delete()... for free
 *   - findByCode(...) -> Spring reads the METHOD NAME and builds:
 *         select ... from short_url where code = ?
 *
 * <ShortUrl, Long> = entity type, primary key type.
 */
public interface ShortUrlJpaRepository extends JpaRepository<ShortUrl, Long> {

    Optional<ShortUrl> findByCode(String code);
}
