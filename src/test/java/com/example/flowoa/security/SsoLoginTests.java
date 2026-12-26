package com.example.flowoa.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

import com.example.flowoa.domain.Department;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.sso.LocalSsoServices;

class SsoLoginTests {
    private static final String ISSUER = "https://login.example.org";
    private final EmployeeRepository employees = mock(EmployeeRepository.class);

    private final LocalSsoServices services = mock(LocalSsoServices.class);
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(4);

    private SsoLogin login(String database) {
        when(services.ready()).thenReturn(true);
        var client = ClientRegistration.withRegistrationId("keycloak")
                .clientId("flow-oa").authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .issuerUri(ISSUER).redirectUri("https://oa.example.org/callback")
                .authorizationUri(ISSUER + "/auth").tokenUri(ISSUER + "/token").build();
        return new SsoLogin(new InMemoryClientRegistrationRepository(client), employees,
                new SsoAccounts(Map.of("employee-id", "zhangwei")),
                services, new MockHttpServletRequest(), passwords, database);
    }

    private DefaultOidcUser identity(String issuer, String subject) {
        var token = OidcIdToken.withTokenValue("test").issuer(issuer).subject(subject)
                .claim("preferred_username", "admin").build();
        return new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_ADMIN")), token);
    }

    @Test
    void onlyLocalEmployeeDeterminesAccountAndPermissions() {
        var employee = new Employee();
        employee.setUsername("zhangwei");
        employee.setRole(Role.EMPLOYEE);
        employee.setDepartment(new Department());
        employee.setPasswordHash("local-test-hash");
        when(employees.findByUsername("zhangwei")).thenReturn(Optional.of(employee));

        var principal = login("jdbc:h2:mem:test").bind(identity(ISSUER, "employee-id"));
        assertThat(principal.getUsername()).isEqualTo("zhangwei");
        assertThat(principal.getPassword()).isNull();
        assertThat(principal.getAuthorities()).extracting("authority").containsExactly("ROLE_EMPLOYEE");
    }

    @Test
    void rejectsUnknownSubjectAndOtherIssuersBeforeEmployeeLookup() {
        var sso = login("jdbc:h2:mem:test");
        assertThatThrownBy(() -> sso.bind(identity(ISSUER, "unbound")))
                .isInstanceOf(OAuth2AuthenticationException.class);
        assertThatThrownBy(() -> sso.bind(identity("https://other.example.org", "employee-id")))
                .isInstanceOf(OAuth2AuthenticationException.class);
        verifyNoInteractions(employees);
    }

    @Test
    void rejectsDisabledEmployeeEvenWithValidBinding() {
        var employee = new Employee();
        employee.setEnabled(false);
        when(employees.findByUsername("zhangwei")).thenReturn(Optional.of(employee));
        assertThatThrownBy(() -> login("jdbc:h2:mem:test").bind(identity(ISSUER, "employee-id")))
                .isInstanceOf(OAuth2AuthenticationException.class);
    }

    @Test
    void persistedDemoAccountCannotUsePublicCredentialsAfterPasswordChange() {
        var sso = login("jdbc:h2:file:./data/flowoa");
        var employee = new Employee();
        employee.setUsername("zhangwei");
        employee.setPasswordHash(passwords.encode("123456"));
        when(employees.findByUsername("zhangwei")).thenReturn(Optional.of(employee));
        assertThat(sso.activeEmployee(ISSUER, "employee-id")).contains(employee);
        employee.setPasswordHash(passwords.encode("changedInTest42"));
        assertThat(sso.activeEmployee(ISSUER, "employee-id")).isEmpty();
    }

    @Test
    void cannotUseUnmanagedIssuerWhenProcessIsUnavailable() {
        var sso = login("jdbc:h2:mem:test");
        when(services.ready()).thenReturn(false);
        assertThat(sso.activeEmployee(ISSUER, "employee-id")).isEmpty();
        verifyNoInteractions(employees);
    }
}
