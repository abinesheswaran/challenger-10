package com.challenger.urlshortener.airport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.lang.reflect.Type;

/**
 * ✈️ AIRPORT ANALOGY
 *   👩‍✈️ Gate staff = HandlerAdapter + Jackson
 *      - before boarding: UNPACK the bag   (JSON  -> Java object)  = afterBodyRead
 *      - after landing:   PACK the bag     (Java object -> JSON)   = beforeBodyWrite
 *
 * These are Spring hooks that run right around the JSON conversion.
 */
@ControllerAdvice
public class GateStaffAdvice extends RequestBodyAdviceAdapter implements ResponseBodyAdvice<Object> {

    private static final Logger log = LoggerFactory.getLogger(GateStaffAdvice.class);

    // ---------- UNPACK (request JSON -> Java) ----------
    @Override
    public boolean supports(MethodParameter p, Type t, Class<? extends HttpMessageConverter<?>> c) {
        return true;   // watch every @RequestBody
    }

    @Override
    public Object afterBodyRead(Object body, HttpInputMessage in, MethodParameter p,
                                Type t, Class<? extends HttpMessageConverter<?>> c) {
        log.info("👩‍✈️ [Gate staff]       unpacked JSON bag -> {}", body);
        return body;
    }

    // ---------- PACK (Java -> response JSON) ----------
    @Override
    public boolean supports(MethodParameter p, Class<? extends HttpMessageConverter<?>> c) {
        return true;   // watch every response body
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter p, MediaType type,
                                  Class<? extends HttpMessageConverter<?>> c,
                                  ServerHttpRequest req, ServerHttpResponse res) {
        if (body == null) {
            log.info("👩‍✈️ [Gate staff]       no bag to pack (empty response body)");
        } else {
            log.info("👩‍✈️ [Gate staff]       packing {} -> JSON", body);
        }
        return body;
    }
}
