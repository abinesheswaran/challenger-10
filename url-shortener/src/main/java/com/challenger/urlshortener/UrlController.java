package com.challenger.urlshortener;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ✈️ AIRPORT ANALOGY: this class is the PLANE. Each method = one flight (gate).
 *
 * Everything in one class, data kept in memory (for now).
 * Later we will split this into Controller -> Service -> Repository -> Postgres.
 *
 * @RestController = @Controller + @ResponseBody
 *   -> Spring creates ONE instance of this class (a "singleton bean")
 *   -> return values are converted to JSON automatically (by Jackson)
 */
@RestController
public class UrlController {

    private static final Logger log = LoggerFactory.getLogger(UrlController.class);

    // code -> long URL.
    // ConcurrentHashMap because Tomcat calls this ONE object from MANY threads at once.
    private final Map<String, String> store = new ConcurrentHashMap<>();

    // The JSON body we expect: {"url": "https://..."}
    // A "record" is a tiny immutable data class (Java 16+).
    record ShortenRequest(String url) {}
    record ShortenResponse(String code, String shortUrl) {}

    /** POST /shorten  ->  creates a short code */
    @PostMapping("/shorten")
    public ShortenResponse shorten(@RequestBody ShortenRequest request) {
        // Simple code: first 6 chars of a random UUID. (Collisions possible, fine for now.)
        String code = UUID.randomUUID().toString().substring(0, 6);
        store.put(code, request.url());

        log.info("✈️ [Plane]            flying! saved {} -> {}", code, request.url());
        return new ShortenResponse(code, "http://localhost:8080/" + code);
    }

    /** GET /{code}  ->  302 redirect to the long URL */
    @GetMapping("/{code}")
    public ResponseEntity<Void> redirect(@PathVariable String code) {
        String longUrl = store.get(code);
        if (longUrl == null) {
            log.info("✈️ [Plane]            code {} not found -> 404", code);
            return ResponseEntity.notFound().build();          // 404
        }
        log.info("✈️ [Plane]            flying! {} -> redirect to {}", code, longUrl);
        return ResponseEntity.status(HttpStatus.FOUND)          // 302
                .location(URI.create(longUrl))                  // "Location" header
                .build();
    }
}
