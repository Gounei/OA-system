package com.example.flowoa.web;

import java.util.Set;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.SecuritySettingsService;

@Controller
@RequestMapping("/admin/security")
@PreAuthorize("hasRole('ADMIN')")
public class SecuritySettingsController {
    private final SecuritySettingsService settings;

    public SecuritySettingsController(SecuritySettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    public String index(Model model) {
        model.addAttribute("chatWatermarkEnabled", settings.chatWatermarkEnabled());
        return "admin/security";
    }

    @PostMapping("/chat-watermark")
    public String update(@AuthenticationPrincipal OaUserDetails user,
                         @RequestParam MultiValueMap<String, String> params,
                         HttpServletResponse response, RedirectAttributes redirect) {
        var values = params.get("enabled");
        if (values == null || values.size() != 1 || !Set.of("true", "false").contains(values.getFirst())) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return "error/error";
        }
        boolean enabled = Boolean.parseBoolean(values.getFirst());
        settings.setChatWatermarkEnabled(user, enabled);
        redirect.addFlashAttribute("success", enabled ? "已开启全员聊天水印" : "已关闭全员聊天水印");
        return "redirect:/admin/security";
    }
}
