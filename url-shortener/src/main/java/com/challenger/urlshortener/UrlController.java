package com.challenger.urlshortener;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * STEP 1: everything in one class, data kept in memory.
 * Later we will split this into Controller -> Service -> Repository -> Postgres.
 *
 * @RestController = @Controller + @ResponseBody
 *   -> Spring creates ONE instance of this class (a "singleton bean")
 *   -> return values are converted to JSON automatically (by Jackson)
 */
@RestController
public class UrlController {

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

        // Prints which Tomcat thread served this request. Watch the logs!
        System.out.println("shorten handled by thread: " + Thread.currentThread().getName());

        // STEP 2 (learning only): print "who called me?" — the call stack, bottom = first caller.
        // We skip noisy frames so only the important hops are shown.
        System.out.println("---- call stack (read bottom -> top) ----");
        for (StackTraceElement frame : new Exception().getStackTrace()) {
            String c = frame.getClassName();
            if (c.contains("Tomcat") || c.contains("coyote") || c.contains("Filter")
                    || c.contains("DispatcherServlet") || c.contains("FrameworkServlet")
                    || c.contains("HandlerAdapter") || c.contains("InvocableHandlerMethod")
                    || c.contains("UrlController")) {
                System.out.println("  " + c + "." + frame.getMethodName());
            }
        }

        return new ShortenResponse(code, "http://localhost:8080/" + code);
    }

    /** GET /{code}  ->  302 redirect to the long URL */
    @GetMapping("/{code}")
    public ResponseEntity<Void> redirect(@PathVariable String code) {
        String longUrl = store.get(code);
        if (longUrl == null) {
            return ResponseEntity.notFound().build();          // 404
        }
        return ResponseEntity.status(HttpStatus.FOUND)          // 302
                .location(URI.create(longUrl))                  // "Location" header
                .build();
    }
}
