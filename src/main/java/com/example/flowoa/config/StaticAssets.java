package com.example.flowoa.config;

import java.time.Duration;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

/** 带内容版本的静态资源可长期复用。无版本地址仍需向服务端确认内容是否变化。 */
@Configuration
public class StaticAssets implements WebMvcConfigurer, HandlerInterceptor {
    private static final Pattern VERSIONED = Pattern.compile("-[0-9a-f]{32}\\.[a-z0-9]+$");
    private static final String IMMUTABLE = CacheControl.maxAge(Duration.ofDays(365))
            .cachePrivate().immutable().getHeaderValue();

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/css/**", "/js/**", "/img/**",
                "/icons.svg", "/favicon.svg", "/webjars/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof ResourceHttpRequestHandler) {
            String path = request.getServletPath();
            boolean versioned = path.startsWith("/webjars/") || VERSIONED.matcher(path).find();
            response.setHeader(HttpHeaders.CACHE_CONTROL, versioned ? IMMUTABLE : "no-cache");
        }
        return true;
    }
}
