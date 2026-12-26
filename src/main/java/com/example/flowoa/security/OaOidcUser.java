package com.example.flowoa.security;

import java.util.Map;

import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import com.example.flowoa.domain.Employee;

/** OIDC 只证明身份。业务权限、账号状态和会话版本仍由 OA 的员工档案决定。 */
public final class OaOidcUser extends OaUserDetails implements OidcUser {
    private static final long serialVersionUID = 1L;
    private final OidcUser identity;

    public OaOidcUser(Employee employee, OidcUser identity) {
        super(employee);
        eraseCredentials();
        this.identity = identity;
    }

    @Override public String getName() { return identity.getName(); }
    @Override public Map<String, Object> getAttributes() { return identity.getAttributes(); }
    @Override public Map<String, Object> getClaims() { return identity.getClaims(); }
    @Override public OidcUserInfo getUserInfo() { return identity.getUserInfo(); }
    @Override public OidcIdToken getIdToken() { return identity.getIdToken(); }
}
