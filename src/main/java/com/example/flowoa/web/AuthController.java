package com.example.flowoa.web;

import java.util.Map;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.ResponseStatus;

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

    // Spring Security 拒绝操作后会原样转发请求方法，覆盖页面读取、表单提交和草稿删除。
    @RequestMapping(path = "/403", method = {RequestMethod.GET, RequestMethod.POST, RequestMethod.DELETE})
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public String forbidden() {
        return "error/403";
    }
}
