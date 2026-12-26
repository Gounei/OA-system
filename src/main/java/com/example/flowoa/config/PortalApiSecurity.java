package com.example.flowoa.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

import com.example.flowoa.sso.LocalSsoCondition;

/** 名片接口只接受门户的访问令牌，不能用 OA 浏览器 Cookie 代替。 */
@Configuration
@Conditional(LocalSsoCondition.class)
public class PortalApiSecurity {
    @Bean
    @Order(1)
    SecurityFilterChain portalApi(HttpSecurity http) throws Exception {
        return http.securityMatcher("/api/sso/me")
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/api/sso/me").authenticated()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                .build();
    }
}
