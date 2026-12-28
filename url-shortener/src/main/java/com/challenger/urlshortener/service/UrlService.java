package com.challenger.urlshortener.service;

import com.challenger.urlshortener.cache.UrlCache;
import com.challenger.urlshortener.exception.UrlNotFoundException;
import com.challenger.urlshortener.repository.ShortUrl;
import com.challenger.urlshortener.repository.ShortUrlRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UrlService {

    private static final Logger log = LoggerFactory.getLogger(UrlService.class);
    private static final int MAX_SAVE_ATTEMPTS = 3;

    private final ShortUrlRepository repository;
    private final CodeGenerator codeGenerator;
    private final UrlCache urlCache;

    public UrlService(ShortUrlRepository repository, CodeGenerator codeGenerator, UrlCache urlCache) {
        this.repository = repository;
        this.codeGenerator = codeGenerator;
        this.urlCache = urlCache;
        log.info("🏗️ [Spring startup]   built UrlService, injected {}", repository.getClass().getSimpleName());
    }

    // Not @Transactional on purpose: each save() is its own transaction,
    // so a retry after a unique-constraint failure starts with a clean one
    public String shorten(String longUrl) {
        for (int attempt = 1; attempt <= MAX_SAVE_ATTEMPTS; attempt++) {
            String code = codeGenerator.next();
            log.info("👨‍✈️ [Pilot]            generated code {} (attempt {}), sending to cargo hold", code, attempt);
            try {
                repository.save(new ShortUrl(code, longUrl));
                return code;
            } catch (DataIntegrityViolationException collision) {
                log.warn("👨‍✈️ [Pilot]            code {} already taken, retrying", code);
            }
        }
        throw new IllegalStateException("Could not generate a unique code after " + MAX_SAVE_ATTEMPTS + " attempts");
    }

    // Cache-aside: memory first, DB only on a miss, then remember the answer
    public String resolve(String code) {
        return urlCache.get(code).orElseGet(() -> {
            log.info("👨‍✈️ [Pilot]            resolving {} from cargo hold", code);
            String longUrl = repository.findByCode(code)
                    .map(ShortUrl::getLongUrl)
                    .orElseThrow(() -> new UrlNotFoundException(code));
            urlCache.put(code, longUrl);
            return longUrl;
        });
    }

    // DB first, then evict: a failed delete must not empty the cache
    @Transactional
    public void remove(String code) {
        log.info("👨‍✈️ [Pilot]            removing {} from cargo hold", code);
        if (repository.deleteByCode(code) == 0) {
            throw new UrlNotFoundException(code);
        }
        urlCache.evict(code);
    }
}
