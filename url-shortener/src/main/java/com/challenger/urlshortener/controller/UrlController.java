package com.challenger.urlshortener.controller;

import com.challenger.urlshortener.service.UrlService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

import static com.challenger.urlshortener.service.CodeGenerator.CODE_LENGTH;

@RestController
public class UrlController {

    private static final Logger log = LoggerFactory.getLogger(UrlController.class);

    private final UrlService urlService;

    public UrlController(UrlService urlService) {
        this.urlService = urlService;
        log.info("🏗️ [Spring startup]   built UrlController, injected UrlService");
    }

    record ShortenRequest(
            @NotBlank
            @Size(max = 2048)
            @Pattern(regexp = "https?://.+", message = "must start with http:// or https://")
            String url) {}

    record ShortenResponse(String code, String shortUrl) {}

    @PostMapping("/shorten")
    public ShortenResponse shorten(@RequestBody @Valid ShortenRequest request) {
        log.info("✈️ [Plane]            boarding, asking pilot to shorten");
        String code = urlService.shorten(request.url());
        return new ShortenResponse(code, "http://localhost:8080/" + code);
    }

    @GetMapping("/{code}")
    public ResponseEntity<Void> redirect(@PathVariable @Size(min = CODE_LENGTH, max = CODE_LENGTH) String code) {
        log.info("✈️ [Plane]            boarding, asking pilot to resolve");
        String longUrl = urlService.resolve(code);
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(longUrl))
                .build();
    }

    @DeleteMapping("/{code}")
    public ResponseEntity<Void> remove(@PathVariable @Size(min = CODE_LENGTH, max = CODE_LENGTH) String code) {
        log.info("✈️ [Plane]            boarding, asking pilot to remove");
        urlService.remove(code);
        return ResponseEntity.noContent().build();
    }
}
