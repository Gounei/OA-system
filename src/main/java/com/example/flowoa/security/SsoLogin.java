package com.example.flowoa.security;

import java.io.IOException;
import java.util.Optional;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.example.flowoa.config.DataInitializer;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.sso.LocalSsoCondition;
import com.example.flowoa.sso.LocalSsoServices;

@Component
@Conditional(LocalSsoCondition.class)
@EnableConfigurationProperties(SsoAccounts.class)
public class SsoLogin {
    private final ClientRegistrationRepository clients;
    private final EmployeeRepository employees;
    private final SsoAccounts settings;
    private final LocalSsoServices services;
    private final PasswordEncoder passwords;
    private final boolean memory;
    private final HttpServletRequest request;

    public SsoLogin(ClientRegistrationRepository clients, EmployeeRepository employees, SsoAccounts settings,
                    LocalSsoServices services, HttpServletRequest request, PasswordEncoder passwords,
                    @Value("${spring.datasource.url}") String database) {
        this.services = services;
        this.passwords = passwords;
        this.memory = database.startsWith("jdbc:h2:mem:");
        this.clients = clients;
        this.employees = employees;
        this.settings = settings;
        this.request = request;
    }

    @Bean
    static HttpSessionEventPublisher sessionEvents() {
        return new HttpSessionEventPublisher();
    }

    public void configure(HttpSecurity http) throws Exception {
        String baseUrl = services.oaUrl();
        // 子进程未就绪或端口被占用时，禁止直接访问授权和回调地址。
        http.addFilterBefore(new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                    throws ServletException, IOException {
                String path = req.getServletPath();
                if (!services.ready() && (path.startsWith("/oauth2/") || path.startsWith("/login/oauth2/"))) {
                    res.sendRedirect("/login?ssoError");
                } else if (!services.ready() && path.startsWith("/logout/connect/")) {
                    res.setStatus(503);
                } else {
                    chain.doFilter(req, res);
                }
            }
        }, SecurityContextHolderFilter.class);
        var resolver = new DefaultOAuth2AuthorizationRequestResolver(clients, "/oauth2/authorization");
        resolver.setAuthorizationRequestCustomizer(builder -> {
            OAuth2AuthorizationRequestCustomizers.withPkce().accept(builder);
            // 身份未绑定时让用户换账号，避免反复自动进入同一次失败的会话。
            if ("true".equals(request.getParameter("switch"))) {
                builder.additionalParameters(parameters -> parameters.put("prompt", "login"));
            }
        });
        var provider = new OidcUserService();
        var logout = new OidcClientInitiatedLogoutSuccessHandler(clients);
        logout.setDefaultTargetUrl("/login?logout");
        logout.setPostLogoutRedirectUri(baseUrl + "/login?logout");
        http.headers(headers -> headers.addHeaderWriter((req, response) -> {
            if (memory && "/login".equals(req.getServletPath())) response.setHeader("X-FlowOA-SSO-Demo", "memory");
        })).oauth2Login(login -> login
                .loginPage("/login")
                .authorizationEndpoint(endpoint -> endpoint.authorizationRequestResolver(resolver))
                .userInfoEndpoint(endpoint -> endpoint.oidcUserService(user -> bind(provider.loadUser(user))))
                .defaultSuccessUrl("/dashboard", true)
                .failureUrl("/login?ssoError"))
            .oidcLogout(oidc -> oidc.backChannel(channel -> channel.logoutUri(baseUrl + "/logout")))
            .logout(config -> config.logoutSuccessHandler((req, res, auth) -> {
                if (services.ready()) logout.onLogoutSuccess(req, res, auth);
                else res.sendRedirect("/login?logout");
            }));
    }

    OaOidcUser bind(OidcUser identity) {
        var token = identity.getIdToken();
        var employee = activeEmployee(token.getClaimAsString("iss"), token.getSubject())
                .orElseThrow(() -> new OAuth2AuthenticationException(new OAuth2Error("access_denied")));
        return new OaOidcUser(employee, identity);
    }

    public Optional<Employee> activeEmployee(String issuer, String subject) {
        String configured = clients.findByRegistrationId("keycloak").getProviderDetails().getIssuerUri();
        if (!services.ready() || subject == null || !configured.equals(issuer)) return Optional.empty();
        return Optional.ofNullable(settings.accounts().get(subject))
                .flatMap(employees::findByUsername)
                .filter(Employee::isEnabled)
                .filter(this::allowDemoIdentity);
    }

    public boolean usesDemoPassword(String username) {
        return !memory && DataInitializer.DEMO_SSO_PASSWORDS.containsKey(username);
    }

    private boolean allowDemoIdentity(Employee employee) {
        if (memory) return true;
        String initial = DataInitializer.DEMO_SSO_PASSWORDS.get(employee.getUsername());
        return initial != null && !employee.isPasswordChangeRequired()
                && passwords.matches(initial, employee.getPasswordHash());
    }
}
