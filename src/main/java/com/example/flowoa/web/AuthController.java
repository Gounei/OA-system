package com.example.flowoa.web;

import java.util.Map;
import java.util.Optional;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import com.example.flowoa.sso.LocalSsoServices;

@Controller
public class AuthController {
    private final Optional<LocalSsoServices> sso;

    public AuthController(Optional<LocalSsoServices> sso) {
        this.sso = sso;
    }

    @GetMapping({ "/", "/index" })
    public String index() {
        return "redirect:/dashboard";
    }

    @GetMapping("/login/sso-status")
    @ResponseBody
    public Map<String, String> ssoStatus() {
        return Map.of("state", sso.map(LocalSsoServices::state).orElse("off"));
    }

    @GetMapping("/login")
    public String login(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken)) {
            return "redirect:/dashboard";
        }
        return "login";
    }

    @GetMapping("/403")
    public String forbidden() {
        return "error/403";
    }
}
