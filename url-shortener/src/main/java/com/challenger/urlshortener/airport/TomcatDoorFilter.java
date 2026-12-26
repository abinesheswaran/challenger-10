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

// Runs before Spring Security, so rejected requests are logged too
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TomcatDoorFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TomcatDoorFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long start = System.currentTimeMillis();
        log.info("🚪 [Tomcat door]      passenger arrived: {} {}", request.getMethod(), request.getRequestURI());

        chain.doFilter(request, response);

        log.info("🚪 [Tomcat door]      leaving, status={} total={}ms",
                response.getStatus(), System.currentTimeMillis() - start);
    }
}
