package com.example.flowoa.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.stereotype.Component;

/** 采集端单独授权，普通 OA 登录或管理员角色均不代替采集凭据。 */
@Component
final class MetricsAccess implements AuthorizationManager<RequestAuthorizationContext> {
    private final byte[] expected;

    MetricsAccess(@Value("${oa.metrics-token:}") String token) {
        expected = token.isBlank() || token.length() < 32 ? null
                : ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public AuthorizationDecision check(Supplier<Authentication> authentication, RequestAuthorizationContext context) {
        var request = context.getRequest();
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        return new AuthorizationDecision(expected != null && "GET".equals(request.getMethod()) && header != null
                && MessageDigest.isEqual(expected, header.getBytes(StandardCharsets.UTF_8)));
    }
}
