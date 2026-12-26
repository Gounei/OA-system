package com.example.flowoa.web;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.WorkspaceCatalog;
import com.example.flowoa.service.WorkspaceService;

@Controller
public class WorkspaceController {
    private final WorkspaceService workspace;
    private final WorkspaceCatalog catalog;

    public WorkspaceController(WorkspaceService workspace, WorkspaceCatalog catalog) {
        this.workspace = workspace;
        this.catalog = catalog;
    }

    @GetMapping("/apps")
    public String apps(@AuthenticationPrincipal OaUserDetails user, Model model) {
        var desktop = workspace.desktop(user);
        model.addAttribute("groups", desktop.groups());
        model.addAttribute("pinned", desktop.pinned());
        model.addAttribute("favoritePaths", desktop.paths());
        return "apps";
    }

    @PostMapping("/apps/favorites")
    public String favorite(@AuthenticationPrincipal OaUserDetails user, @RequestParam String path,
                           @RequestParam boolean pinned, RedirectAttributes redirect) {
        try {
            workspace.pin(user, path, pinned);
        } catch (BusinessException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/apps";
    }

    @GetMapping("/manage")
    @PreAuthorize("hasAnyRole('ADMIN','HR')")
    public String manage(@AuthenticationPrincipal OaUserDetails user, Model model) {
        model.addAttribute("org", workspace.organization());
        model.addAttribute("groups", new WorkspaceService.Desktop(catalog.management(user), List.of()).groups());
        return "manage";
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAnyRole('ADMIN','HR')")
    public String roles(Model model) {
        model.addAttribute("overview", workspace.permissions());
        return "roles";
    }
}
