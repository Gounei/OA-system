package com.example.flowoa.web;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.CacheAdminService;

@Controller
@RequestMapping("/admin/cache")
@PreAuthorize("hasRole('ADMIN')")
public class CacheController {

    private final CacheAdminService cacheAdminService;

    public CacheController(CacheAdminService cacheAdminService) {
        this.cacheAdminService = cacheAdminService;
    }

    @GetMapping
    public String index(Model model) {
        model.addAttribute("overview", cacheAdminService.overview());
        return "cache/index";
    }

    @PostMapping("/{name}/clear")
    public String clear(@PathVariable String name, @AuthenticationPrincipal OaUserDetails user,
                        RedirectAttributes redirectAttributes) {
        cacheAdminService.clear(name, user.getId());
        redirectAttributes.addFlashAttribute("success", "缓存已清空");
        return "redirect:/admin/cache";
    }

    @PostMapping("/clear-all")
    public String clearAll(@AuthenticationPrincipal OaUserDetails user, RedirectAttributes redirectAttributes) {
        int count = cacheAdminService.clearAll(user.getId());
        redirectAttributes.addFlashAttribute("success", "已清空全部 " + count + " 项业务缓存");
        return "redirect:/admin/cache";
    }
}
