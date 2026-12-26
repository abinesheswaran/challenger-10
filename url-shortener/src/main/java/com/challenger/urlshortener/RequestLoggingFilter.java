package com.challenger.urlshortener;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * STEP 2: a Servlet Filter.
 *
 * Filters run BEFORE Spring MVC (DispatcherServlet) and AFTER it, like a wrapper:
 *
 *   Tomcat -> [Filter 1 -> Filter 2 -> ... -> DispatcherServlet -> Controller] -> back out
 *
 * Spring Security (later!) is just a bunch of filters in this same chain.
 * That's why understanding filters = understanding security.
 *
 * @Component -> Spring Boot auto-registers this filter for every URL.
 */
@Component
public class RequestLoggingFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long start = System.currentTimeMillis();
        System.out.println(">>> [Filter] IN  " + request.getMethod() + " " + request.getRequestURI()
                + "  thread=" + Thread.currentThread().getName());

        // Hand the request to the NEXT thing in the chain.
        // If we did NOT call this, the controller would never run (this is how security blocks requests).
        chain.doFilter(request, response);

        // Code here runs AFTER the controller has finished.
        System.out.println("<<< [Filter] OUT status=" + response.getStatus()
                + "  took=" + (System.currentTimeMillis() - start) + "ms");
    }
}
