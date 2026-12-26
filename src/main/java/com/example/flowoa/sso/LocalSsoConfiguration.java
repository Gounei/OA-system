package com.example.flowoa.sso;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

@Configuration(proxyBeanMethods = false)
@Conditional(LocalSsoCondition.class)
public class LocalSsoConfiguration {
    @Bean
    LocalSsoServices localSsoServices(@Value("${server.port}") int oaPort, @Value("${oa.sso.idp-port}") int idpPort,
                                      @Value("${oa.sso.portal-port}") int portalPort) {
        return new LocalSsoServices(oaPort, idpPort, portalPort,
                Path.of(System.getProperty("user.home"), ".cache", "flowoa-sso", "local"));
    }

    // 显式配置本机端点，避免 Spring 在创建登录表单时同步访问尚未启动的认证中心。
    @Bean
    InMemoryClientRegistrationRepository localClients(LocalSsoServices services) {
        String oidc = services.issuer() + "/protocol/openid-connect";
        var client = ClientRegistration.withRegistrationId("keycloak")
                .clientId("flow-oa").clientSecret(services.clientSecret())
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(services.oaUrl() + "/login/oauth2/code/keycloak")
                .scope("openid", "profile", "email")
                .issuerUri(services.issuer()).authorizationUri(oidc + "/auth").tokenUri(oidc + "/token")
                .jwkSetUri(oidc + "/certs").userInfoUri(oidc + "/userinfo").userNameAttributeName("sub")
                .providerConfigurationMetadata(Map.of("end_session_endpoint", oidc + "/logout"))
                .build();
        return new InMemoryClientRegistrationRepository(client);
    }

    @Bean
    JwtDecoder portalTokenDecoder(LocalSsoServices services) {
        var decoder = NimbusJwtDecoder.withJwkSetUri(services.issuer() + "/protocol/openid-connect/certs").build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(services.issuer()),
                new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains("flow-oa"))));
        return token -> {
            if (!services.ready()) throw new BadJwtException("本地认证中心未就绪");
            return decoder.decode(token);
        };
    }
}
