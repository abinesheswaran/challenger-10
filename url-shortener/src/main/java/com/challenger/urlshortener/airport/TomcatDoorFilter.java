package com.challenger.urlshortener.airport;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicLong;

// Runs before Spring Security, so rejected requests are logged too
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TomcatDoorFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TomcatDoorFilter.class);

    private final AtomicLong passengerCounter = new AtomicLong();

    // In Kubernetes, HOSTNAME is the pod name, so responses show which pod served them
    private final String servedBy = System.getenv().getOrDefault("HOSTNAME", "local");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/actuator");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long passenger = passengerCounter.incrementAndGet();
        long start = System.currentTimeMillis();

        log.info("");
        log.info("**************** PASSENGER #{} START: {} {} ****************",
                passenger, request.getMethod(), request.getRequestURI());
        log.info("🚪 [Tomcat door]      passenger arrived: {} {}", request.getMethod(), request.getRequestURI());
        response.setHeader("X-Served-By", servedBy);

        try {
            chain.doFilter(request, response);
        } finally {
            log.info("🚪 [Tomcat door]      leaving, status={} total={}ms",
                    response.getStatus(), System.currentTimeMillis() - start);
            log.info("**************** PASSENGER #{} END: status={} ****************",
                    passenger, response.getStatus());
        }
    }
}
