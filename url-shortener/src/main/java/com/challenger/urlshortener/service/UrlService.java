package com.challenger.urlshortener.service;

import com.challenger.urlshortener.repository.ShortUrl;
import com.challenger.urlshortener.repository.ShortUrlRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
public class UrlService {

    private static final Logger log = LoggerFactory.getLogger(UrlService.class);

    private final ShortUrlRepository repository;

    public UrlService(ShortUrlRepository repository) {
        this.repository = repository;
        log.info("🏗️ [Spring startup]   built UrlService, injected {}", repository.getClass().getSimpleName());
    }

    public String shorten(String longUrl) {
        String code = UUID.randomUUID().toString().substring(0, 6);
        log.info("👨‍✈️ [Pilot]            generated code {}, sending to cargo hold", code);
        repository.save(new ShortUrl(code, longUrl));
        return code;
    }

    public Optional<String> resolve(String code) {
        log.info("👨‍✈️ [Pilot]            resolving {} from cargo hold", code);
        return repository.findByCode(code).map(ShortUrl::getLongUrl);
    }

    @Transactional
    public boolean remove(String code) {
        log.info("👨‍✈️ [Pilot]            removing {} from cargo hold", code);
        return repository.deleteByCode(code) > 0;
    }
}
