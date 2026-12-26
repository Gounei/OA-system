package com.example.flowoa.web;

import java.util.Map;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.example.flowoa.dto.ApplicationDetailView;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalRouting;
import com.example.flowoa.service.CopyService;

@Controller
@RequestMapping("/applications")
public class ApplicationDetailController {
    private final ApplicationService applicationService;
    private final ApplicationDocument document;
    private final ApprovalRouting routing;
    private final CopyService copies;

    public ApplicationDetailController(ApplicationService applicationService, ApplicationDocument document,
            ApprovalRouting routing, CopyService copies) {
        this.applicationService = applicationService;
        this.document = document;
        this.routing = routing;
        this.copies = copies;
    }

    @GetMapping("/{id}")
    public String detail(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user,
                         @ModelAttribute("query") ApplicationController.ListFilter query,
                         @RequestParam Map<String, String> params, Model model) {
        var view = applicationService.detail(id, user.getId());
        var filter = query.normalized(user.getRole().isCompanyApplications(), null);
        model.addAttribute("origin", ApplicationOrigin.resolve(params, filter, user, view));
        document.populate(view, user, model);
        collaboration(view, user, model);
        return "applications/detail";
    }

    @GetMapping("/{id}/preview")
    public String preview(@PathVariable Long id, @RequestParam Long taskId,
                          @AuthenticationPrincipal OaUserDetails user, Model model) {
        ApplicationDetailView view;
        try {
            view = applicationService.detail(id, user.getId());
        } catch (BusinessException denied) {
            throw new AccessDeniedException("待办不可用");
        }
        // 可查阅整份单据的用户也需有权处理这一项具体任务。
        if (!taskId.equals(view.getActionableTaskId())) throw new AccessDeniedException("待办已变更");
        document.populate(view, user, model);
        model.addAttribute("canAddSigner", view.getTasks().stream()
                .anyMatch(t -> !t.isExtra() && taskId.equals(t.getId())));
        return "approvals/preview";
    }

    private void collaboration(ApplicationDetailView view, OaUserDetails user, Model model) {
        var app = view.getApplication();
        Long id = app.getId();
        boolean owner = app.getApplicant().getId().equals(user.getId());
        view.getTasks().stream().filter(t -> !t.isExtra() && t.getId().equals(view.getActionableTaskId()))
                .findFirst().ifPresent(t -> model.addAttribute("signers", routing.additionalCandidates(t, view.getTasks())));
        if (owner || view.getActionableTaskId() != null) {
            var records = copies.recipients(id);
            var excluded = new java.util.HashSet<Long>();
            excluded.add(app.getApplicant().getId());
            excluded.add(user.getId());
            records.forEach(c -> excluded.add(c.getRecipientId()));
            model.addAttribute("ccRecords", records);
            model.addAttribute("excludeCopies", excluded.stream().limit(250).map(String::valueOf)
                    .collect(java.util.stream.Collectors.joining(",")));
        } else {
            var sent = copies.sentBy(id, user.getId());
            if (!sent.isEmpty()) {
                model.addAttribute("ccRecords", sent);
            }
        }
    }
}
