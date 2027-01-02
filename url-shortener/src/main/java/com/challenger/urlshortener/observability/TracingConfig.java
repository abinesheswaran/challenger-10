package com.challenger.urlshortener.observability;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Configuration
public class TracingConfig {

    @Bean
    ObservationPredicate skipActuatorTraces() {
        return (name, context) -> !isActuatorRequest(context);
    }

    private static boolean isActuatorRequest(Observation.Context context) {
        if (context instanceof ServerRequestObservationContext request) {
            return request.getCarrier().getRequestURI().startsWith("/actuator");
        }
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes current
                && current.getRequest().getRequestURI().startsWith("/actuator");
    }
}
