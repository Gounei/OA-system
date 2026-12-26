package com.example.flowoa.security;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.stereotype.Component;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.repository.EmployeeRepository;
import jakarta.servlet.http.HttpServletRequest;

@Component
@Profile("sso & demo & !prod & !mysql")
@EnableConfigurationProperties(SsoAccounts.class)
public class SsoLogin {
    private final ClientRegistrationRepository clients;
    private final EmployeeRepository employees;
    private final SsoAccounts settings;
    private final String baseUrl;
    private final HttpServletRequest request;

    public SsoLogin(ClientRegistrationRepository clients, EmployeeRepository employees, SsoAccounts settings,
                    @Value("${server.port}") int port, HttpServletRequest request,
                    @Value("${spring.datasource.url}") String database) {
        if (!database.startsWith("jdbc:h2:mem:")) {
            throw new IllegalStateException("SSO 演示仅允许使用独立的 H2 内存数据库");
        }
        this.clients = clients;
        this.employees = employees;
        this.settings = settings;
        this.baseUrl = "http://127.0.0.1:" + port;
        this.request = request;
    }

    @Bean
    static HttpSessionEventPublisher sessionEvents() {
        return new HttpSessionEventPublisher();
    }

    public void configure(HttpSecurity http) throws Exception {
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
            if ("/login".equals(req.getServletPath())) response.setHeader("X-FlowOA-SSO-Demo", "memory");
        })).oauth2Login(login -> login
                .loginPage("/login")
                .authorizationEndpoint(endpoint -> endpoint.authorizationRequestResolver(resolver))
                .userInfoEndpoint(endpoint -> endpoint.oidcUserService(user -> bind(provider.loadUser(user))))
                .defaultSuccessUrl("/dashboard", true)
                .failureUrl("/login?ssoError"))
            .oidcLogout(oidc -> oidc.backChannel(channel -> channel.logoutUri(baseUrl + "/logout")))
            .logout(config -> config.logoutSuccessHandler(logout));
    }

    OaOidcUser bind(OidcUser identity) {
        var token = identity.getIdToken();
        var employee = activeEmployee(token.getClaimAsString("iss"), token.getSubject())
                .orElseThrow(() -> new OAuth2AuthenticationException(new OAuth2Error("access_denied")));
        return new OaOidcUser(employee, identity);
    }

    public Optional<Employee> activeEmployee(String issuer, String subject) {
        String configured = clients.findByRegistrationId("keycloak").getProviderDetails().getIssuerUri();
        if (subject == null || !configured.equals(issuer)) return Optional.empty();
        return Optional.ofNullable(settings.accounts().get(subject))
                .flatMap(employees::findByUsername)
                .filter(Employee::isEnabled);
    }
}
