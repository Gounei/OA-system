package com.example.flowoa.web;

import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestAttribute;

import com.example.flowoa.security.OaOidcUser;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.sso.LocalSsoServices;

@ControllerAdvice
public class GlobalModelAdvice {
    private final Optional<LocalSsoServices> sso;

    public GlobalModelAdvice(Optional<LocalSsoServices> sso) {
        this.sso = sso;
    }

    @ModelAttribute
    public void addCommonAttributes(Model model, HttpServletRequest request, @AuthenticationPrincipal OaUserDetails user,
                                    @RequestAttribute(required = false) OaUserDetails currentProfile) {
        String state = sso.map(LocalSsoServices::state).orElse("off");
        model.addAttribute("ssoEnabled", "ready".equals(state));
        model.addAttribute("ssoStarting", "starting".equals(state));
        model.addAttribute("ssoAuthenticated", "ready".equals(state) && user instanceof OaOidcUser);
        sso.ifPresent(services -> {
            if ("/login".equals(request.getServletPath())) {
                String switchAccount = request.getParameter("ssoError") != null ? "?switch=true" : "";
                model.addAttribute("ssoLoginUrl", services.oaUrl() + "/oauth2/authorization/keycloak" + switchAccount);
            }
            model.addAttribute("ssoPortalUrl", services.portalUrl());
        });
        if (user != null) model.addAttribute("loginUser", currentProfile == null ? user : currentProfile);
    }
}
