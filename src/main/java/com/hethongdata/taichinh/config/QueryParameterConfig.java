package com.hethongdata.taichinh.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.HashSet;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Reject misspelled filters before Spring MVC silently ignores them. */
@Configuration
public class QueryParameterConfig implements WebMvcConfigurer, HandlerInterceptor {
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns(
                "/api/admin/records/**", "/api/external-financial-data/fetch",
                "/api/v1/securities/*/statements", "/api/v1/securities/*/statements/*");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) return true;
        var declared = new HashSet<String>();
        for (var parameter : method.getMethod().getParameters()) {
            var query = parameter.getAnnotation(RequestParam.class);
            if (query == null) continue;
            String name = query.name().isEmpty() ? query.value() : query.name();
            declared.add(name.isEmpty() ? parameter.getName() : name);
        }
        var names = request.getParameterNames();
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            if (!declared.contains(name)) throw new IllegalArgumentException("Unknown query parameter: " + name);
            if (request.getParameterValues(name).length > 1)
                throw new IllegalArgumentException("Repeated query parameter: " + name);
        }
        return true;
    }
}
