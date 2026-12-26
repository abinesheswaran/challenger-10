package com.challenger.urlshortener.controller;

import com.challenger.urlshortener.service.UrlService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

/**
 * ✈️ PLANE DOOR / CABIN CREW: the "web" layer. Only HTTP stuff lives here:
 *   - read the request (URL, JSON)
 *   - call the pilot (service)
 *   - turn the result into an HTTP response (JSON, 200 / 302 / 404)
 * NO business logic here.
 *
 * @RestController = @Controller + @ResponseBody
 *   -> Spring creates ONE instance (a "singleton bean")
 *   -> return values are converted to JSON by Jackson
 */
@RestController
public class UrlController {

    private static final Logger log = LoggerFactory.getLogger(UrlController.class);

    private final UrlService urlService;

    // Spring injects the UrlService bean here (constructor injection).
    public UrlController(UrlService urlService) {
        this.urlService = urlService;
        log.info("🏗️ [Spring startup]   built UrlController, injected UrlService");
    }

    // The JSON shapes for this endpoint (DTOs = Data Transfer Objects).
    record ShortenRequest(String url) {}
    record ShortenResponse(String code, String shortUrl) {}

    /** POST /shorten  ->  creates a short code */
    @PostMapping("/shorten")
    public ShortenResponse shorten(@RequestBody ShortenRequest request) {
        log.info("✈️ [Plane]            boarding, asking pilot to shorten");
        String code = urlService.shorten(request.url());
        return new ShortenResponse(code, "http://localhost:8080/" + code);
    }

    /** GET /{code}  ->  302 redirect to the long URL, or 404 */
    @GetMapping("/{code}")
    public ResponseEntity<Void> redirect(@PathVariable String code) {
        log.info("✈️ [Plane]            boarding, asking pilot to resolve");
        return urlService.resolve(code)
                .map(longUrl -> ResponseEntity.status(HttpStatus.FOUND)   // 302
                        .location(URI.create(longUrl))                    // "Location" header
                        .<Void>build())
                .orElse(ResponseEntity.notFound().build());               // 404
    }
}
