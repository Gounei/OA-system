package com.example.flowoa.web;

import java.util.Set;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.ResponseEntity;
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

    private Boolean requestedState(MultiValueMap<String, String> params) {
        var values = params.get("enabled");
        if (values == null || values.size() != 1 || !Set.of("true", "false").contains(values.getFirst())) return null;
        return Boolean.valueOf(values.getFirst());
    }

    public record WatermarkState(Long actor, boolean enabled) {}

    @PostMapping(value = "/chat-watermark", params = "inline=true")
    public ResponseEntity<WatermarkState> updateInline(@AuthenticationPrincipal OaUserDetails user,
                                                       @RequestParam MultiValueMap<String, String> params) {
        Boolean enabled = requestedState(params);
        if (enabled == null) return ResponseEntity.badRequest().build();
        settings.setChatWatermarkEnabled(user, enabled);
        return ResponseEntity.ok(new WatermarkState(user.getId(), enabled));
    }

    @PostMapping("/chat-watermark")
    public String update(@AuthenticationPrincipal OaUserDetails user,
                         @RequestParam MultiValueMap<String, String> params,
                         HttpServletResponse response, RedirectAttributes redirect) {
        Boolean enabled = requestedState(params);
        if (enabled == null) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return "error/error";
        }
        settings.setChatWatermarkEnabled(user, enabled);
        redirect.addFlashAttribute("success", enabled ? "已开启全员聊天水印" : "已关闭全员聊天水印");
        return "redirect:/admin/security";
    }
}
