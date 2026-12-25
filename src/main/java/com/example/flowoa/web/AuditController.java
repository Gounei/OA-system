package com.example.flowoa.web;

import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.example.flowoa.domain.AuditLog;
import com.example.flowoa.service.AuditService;

@Controller
@RequestMapping("/audit")
@PreAuthorize("hasRole('ADMIN')")
public class AuditController {

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping
    public String list(@RequestParam(required = false) String keyword,
                       @RequestParam(required = false) String action,
                       @RequestParam(defaultValue = "0") int page, Model model) {
        Page<AuditLog> logs = auditService.search(keyword, action, page);
        model.addAttribute("logs", logs);
        model.addAttribute("pageNumbers", PageSupport.numbers(logs));
        model.addAttribute("actions", AuditService.ACTIONS);
        model.addAttribute("keyword", keyword == null ? "" : keyword);
        model.addAttribute("selectedAction", action == null ? "" : action);
        return "audit/list";
    }
}
