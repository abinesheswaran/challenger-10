package com.challenger.urlshortener.repository;

import java.util.Optional;

public interface UrlRepository {

    void save(String code, String longUrl);

    Optional<String> findByCode(String code);
}
