package com.challenger.urlshortener.airport;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * ✈️ AIRPORT ANALOGY
 *   🏛️ Hall = DispatcherServlet
 *   📺 Departure board = HandlerMapping (URL -> which controller method = which gate)
 *
 * An Interceptor runs INSIDE Spring MVC, right AFTER the HandlerMapping picked the gate,
 * so here we already know WHICH method will handle the request.
 * (Filters run before Spring MVC and don't know that.)
 */
@Component
public class DepartureBoardInterceptor implements HandlerInterceptor, WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(DepartureBoardInterceptor.class);

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof HandlerMethod gate) {
            log.info("📺 [Departure board]  {} {} -> gate {}#{}",
                    request.getMethod(), request.getRequestURI(),
                    gate.getBeanType().getSimpleName(), gate.getMethod().getName());
        }
        return true;   // true = continue to the gate. false = stop here.
    }

    // Registers this interceptor with Spring MVC
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }
}
