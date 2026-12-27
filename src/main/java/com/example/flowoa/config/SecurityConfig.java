package com.example.flowoa.config;

import java.util.Optional;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.actuate.autoconfigure.security.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.web.context.request.async.WebAsyncUtils;

import com.example.flowoa.security.AccountStatusFilter;
import com.example.flowoa.security.OaUserDetailsService;
import com.example.flowoa.security.SsoLogin;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   OaUserDetailsService userDetailsService,
                                                   AccountStatusFilter accountStatusFilter,
                                                   Optional<SsoLogin> sso,
                                                   MetricsAccess metrics) throws Exception {
        http
                .userDetailsService(userDetailsService)
                .authorizeHttpRequests(auth -> auth
                        // 注销后，MVC 会异步派发已建立的 SSE 收尾。首次订阅和所有数据请求仍需登录。
                        .requestMatchers(r -> r.getDispatcherType() == DispatcherType.ASYNC
                                && "GET".equals(r.getMethod())
                                && r.getRequestURI().equals(r.getContextPath() + "/api/chat/updates")
                                && WebAsyncUtils.getAsyncManager(r).hasConcurrentResult()).permitAll()
                        .requestMatchers(HttpMethod.GET, "/healthz").permitAll()
                        .requestMatchers(EndpointRequest.to("prometheus")).access(metrics)
                        .requestMatchers(EndpointRequest.toAnyEndpoint()).denyAll()
                        .requestMatchers("/css/**", "/js/**", "/img/**", "/icons.svg", "/favicon.svg").permitAll()
                        .requestMatchers("/login", "/login/sso-status", "/error", "/403").permitAll()
                        .requestMatchers("/payments/**").hasRole("FINANCE")
                        .requestMatchers("/employees/**", "/departments/**", "/manage", "/delegations/**", "/roles").hasAnyRole("ADMIN", "HR")
                        .requestMatchers("/workflow/**", "/audit/**", "/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .formLogin(form -> form
                        .loginPage("/login")
                        .loginProcessingUrl("/login")
                        .usernameParameter("username")
                        .passwordParameter("password")
                        .defaultSuccessUrl("/dashboard", true)
                        .failureUrl("/login?error")
                        .permitAll())
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessUrl("/login?logout")
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies("JSESSIONID")
                        .permitAll())
                .exceptionHandling(exception -> exception.accessDeniedPage("/403"))
                .sessionManagement(session -> session.sessionFixation(fixation -> fixation.migrateSession()))
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin()))
                .addFilterAfter(accountStatusFilter, SecurityContextHolderFilter.class);

        if (sso.isPresent()) sso.get().configure(http);
        return http.build();
    }
}
