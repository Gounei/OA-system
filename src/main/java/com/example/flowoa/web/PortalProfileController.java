package com.example.flowoa.web;

import org.springframework.context.annotation.Conditional;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.flowoa.security.SsoLogin;
import com.example.flowoa.sso.LocalSsoCondition;

@RestController
@Conditional(LocalSsoCondition.class)
public class PortalProfileController {
    private final SsoLogin sso;

    public PortalProfileController(SsoLogin sso) {
        this.sso = sso;
    }

    public record EmployeeCard(String username, String fullName, String email, String department, String role) {}

    @GetMapping("/api/sso/me")
    public ResponseEntity<EmployeeCard> card(@AuthenticationPrincipal Jwt token) {
        // Spring Security 已校验签名、有效期、签发方和受众。只允许门户查询当前本人。
        if (!"flow-portal".equals(token.getClaimAsString("azp"))) {
            return ResponseEntity.status(403).build();
        }
        return sso.activeEmployee(token.getClaimAsString("iss"), token.getSubject())
                .map(e -> ResponseEntity.ok(new EmployeeCard(e.getUsername(), e.getFullName(), e.getEmail(),
                        e.getDepartment().getName(), e.getRole().getLabel())))
                .orElseGet(() -> ResponseEntity.status(403).build());
    }
}
