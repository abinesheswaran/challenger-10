package com.challenger.urlshortener.service;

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

    public UrlService(ShortUrlRepository repository, CodeGenerator codeGenerator) {
        this.repository = repository;
        this.codeGenerator = codeGenerator;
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

    @Transactional(readOnly = true)
    public String resolve(String code) {
        log.info("👨‍✈️ [Pilot]            resolving {} from cargo hold", code);
        return repository.findByCode(code)
                .map(ShortUrl::getLongUrl)
                .orElseThrow(() -> new UrlNotFoundException(code));
    }

    @Transactional
    public void remove(String code) {
        log.info("👨‍✈️ [Pilot]            removing {} from cargo hold", code);
        if (repository.deleteByCode(code) == 0) {
            throw new UrlNotFoundException(code);
        }
    }
}
