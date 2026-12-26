package com.challenger.urlshortener.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 🛂 PASSPORT CHECK = Spring Security.
 *
 * Spring Security adds ONE filter to Tomcat's chain. Inside it is its OWN mini-chain of
 * security filters. The important one for us: BearerTokenAuthenticationFilter, which
 *   1. reads "Authorization: Bearer <jwt>"
 *   2. reads "kid" from the JWT header, finds that key in the JWKS (downloaded once, cached)
 *   3. verifies the signature, "exp" (not expired) and "iss" (our auth server)
 *   4. OK  -> stores the user in SecurityContext, continue
 *      BAD -> 401, the request never reaches the controller
 */
@Configuration
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            // WHO can go WHERE (checked top to bottom, first match wins)
            .authorizeHttpRequests(auth -> auth
                // shorten needs a valid token AND the "url:write" scope from the token
                // (Spring turns scope "url:write" into the authority "SCOPE_url:write")
                .requestMatchers(HttpMethod.POST, "/shorten").hasAuthority("SCOPE_url:write")
                // redirects are public: anyone clicking a short link must not need a token
                .requestMatchers(HttpMethod.GET, "/*").permitAll()
                .anyRequest().authenticated()
            )
            // Turn on JWT checking, and log WHY a passenger was rejected
            .oauth2ResourceServer(rs -> rs
                .jwt(jwt -> {})
                .authenticationEntryPoint(loggingEntryPoint())
            )
            // Stateless API: no HTTP session, every request must carry its token
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // CSRF protects cookie-based browser logins. We use bearer tokens, so it's not needed.
            .csrf(csrf -> csrf.disable())
            // Our own log line right AFTER the token was checked
            .addFilterAfter(new PassportOkLogFilter(), BearerTokenAuthenticationFilter.class);

        return http.build();
    }

    /** Called when a request is rejected (no token / bad token). Logs, then sends the normal 401. */
    private AuthenticationEntryPoint loggingEntryPoint() {
        BearerTokenAuthenticationEntryPoint standard = new BearerTokenAuthenticationEntryPoint();
        return (request, response, ex) -> {
            log.info("🛂 [Passport check]   REJECTED -> 401: {}", ex.getMessage());
            standard.commence(request, response, ex);
        };
    }

    /** Logs who the passenger is, if the token was valid. (Not a @Component: only used inside security.) */
    static class PassportOkLogFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        FilterChain chain) throws ServletException, IOException {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName())) {
                log.info("🛂 [Passport check]   OK: user={} authorities={}", auth.getName(), auth.getAuthorities());
            } else {
                log.info("🛂 [Passport check]   no passport (anonymous), checking if this gate is public");
            }
            chain.doFilter(request, response);
        }
    }
}
