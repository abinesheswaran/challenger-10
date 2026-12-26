package com.challenger.urlshortener.repository;

import java.util.Optional;

/**
 * 🧳 CARGO HOLD: the "storage" layer. Only job: save and find data.
 *
 * WHY AN INTERFACE?
 *   The pilot (service) only knows "there is a cargo hold that can save and find".
 *   It doesn't care if it's a HashMap, Postgres or Redis.
 *   Next step we swap the in-memory version for Postgres, and the service does NOT change.
 */
public interface UrlRepository {

    void save(String code, String longUrl);

    // Optional = "maybe there is a value, maybe not" (a safer alternative to returning null)
    Optional<String> findByCode(String code);
}
