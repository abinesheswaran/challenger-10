package com.challenger.urlshortener.airport;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * ✈️ AIRPORT ANALOGY
 *   🚪 Tomcat (entrance door) let the passenger in and gave them an escort (= thread).
 *   🛂 This filter = a SECURITY CHECKPOINT. Every passenger passes here, in and out.
 *
 * Spring Security (later) = the ID + boarding-pass check, a filter just like this one.
 * If a filter does NOT call chain.doFilter(), the passenger never reaches the plane.
 */
@Component
public class SecurityCheckFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SecurityCheckFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long start = System.currentTimeMillis();
        log.info("🚪 [Tomcat door]      passenger arrived: {} {}", request.getMethod(), request.getRequestURI());
        log.info("🛂 [Security check]   passed, walking to the hall (DispatcherServlet)");

        chain.doFilter(request, response);   // let the passenger continue

        // ---- everything below runs on the way BACK ----
        log.info("🛂 [Security check]   leaving, status={} total={}ms",
                response.getStatus(), System.currentTimeMillis() - start);
    }
}
