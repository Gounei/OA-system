package com.example.flowportal;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.session.HttpSessionEventPublisher;

@Configuration
class PortalSecurity {
    // 同一员工在不同浏览器登录时，访问令牌和刷新令牌各自随会话回收。
    @Bean
    OAuth2AuthorizedClientRepository portalClients() {
        return new HttpSessionOAuth2AuthorizedClientRepository();
    }

    // 会话过期或更换 ID 时，同时清理或更新 Spring Security 的 OIDC 会话索引。
    @Bean
    HttpSessionEventPublisher sessionEvents() {
        return new HttpSessionEventPublisher();
    }

    @Bean
    SecurityFilterChain portalFilterChain(HttpSecurity http, ClientRegistrationRepository clients,
            @Value("${portal.oa-url}") String oaUrl, @Value("${server.port}") int port) throws Exception {
        var resolver = new DefaultOAuth2AuthorizationRequestResolver(clients, "/oauth2/authorization");
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        var logout = new OidcClientInitiatedLogoutSuccessHandler(clients);
        logout.setPostLogoutRedirectUri(oaUrl + "/login?logout");
        logout.setDefaultTargetUrl(oaUrl + "/login");
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/favicon.svg", "/portal.css", "/access-denied", "/error").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(new LoginUrlAuthenticationEntryPoint("/oauth2/authorization/keycloak"))
                        .accessDeniedPage("/access-denied"))
                .oauth2Login(login -> login
                        .authorizationEndpoint(endpoint -> endpoint.authorizationRequestResolver(resolver))
                        .failureUrl("/access-denied"))
                .logout(config -> config.logoutSuccessHandler(logout))
                .oidcLogout(oidc -> oidc.backChannel(back -> back.logoutUri("http://127.0.0.1:" + port + "/logout")))
                .build();
    }
}
