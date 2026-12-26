package com.example.flowoa.web;

import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import com.example.flowoa.dto.ChangePasswordForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.security.SsoLogin;
import com.example.flowoa.service.EmployeeService;

@Controller
@RequestMapping("/profile")
public class ProfileController {

    private final EmployeeService employeeService;

    private final Optional<SsoLogin> sso;

    public ProfileController(EmployeeService employeeService, Optional<SsoLogin> sso) {
        this.employeeService = employeeService;
        this.sso = sso;
    }

    @ModelAttribute("usesDemoPassword")
    boolean usesDemoPassword(@AuthenticationPrincipal OaUserDetails user) {
        return sso.map(login -> login.usesDemoPassword(user.getUsername())).orElse(false);
    }

    @GetMapping
    public String profile(@AuthenticationPrincipal OaUserDetails user, Model model) {
        if (!model.containsAttribute("passwordForm")) {
            model.addAttribute("passwordForm", new ChangePasswordForm());
        }
        model.addAttribute("employee", employeeService.getById(user.getId()));
        return "profile/index";
    }

    @PostMapping("/password")
    public String changePassword(@AuthenticationPrincipal OaUserDetails user,
                                 @Valid @ModelAttribute("passwordForm") ChangePasswordForm form,
                                 BindingResult bindingResult, Model model, Authentication authentication,
                                 HttpServletRequest request, HttpServletResponse response) {
        model.addAttribute("employee", employeeService.getById(user.getId()));
        if (bindingResult.hasErrors()) {
            return "profile/index";
        }
        try {
            employeeService.changePassword(user.getId(), form);
        } catch (BusinessException exception) {
            model.addAttribute("passwordError", exception.getMessage());
            return "profile/index";
        }
        new SecurityContextLogoutHandler().logout(request, response, authentication);
        return "redirect:/login?changed";
    }
}
