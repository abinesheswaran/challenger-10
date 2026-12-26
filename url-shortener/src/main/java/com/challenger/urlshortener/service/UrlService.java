package com.challenger.urlshortener.service;

import com.challenger.urlshortener.repository.UrlRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

@Service
public class UrlService {

    private static final Logger log = LoggerFactory.getLogger(UrlService.class);

    private final UrlRepository repository;

    public UrlService(UrlRepository repository) {
        this.repository = repository;
        log.info("🏗️ [Spring startup]   built UrlService, injected {}", repository.getClass().getSimpleName());
    }

    public String shorten(String longUrl) {
        String code = UUID.randomUUID().toString().substring(0, 6);
        log.info("👨‍✈️ [Pilot]            generated code {}", code);
        repository.save(code, longUrl);
        return code;
    }

    public Optional<String> resolve(String code) {
        log.info("👨‍✈️ [Pilot]            resolving {}", code);
        return repository.findByCode(code);
    }
}
