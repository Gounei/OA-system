package com.example.flowoa.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalFlow;
import com.example.flowoa.domain.ApprovalFlowStep;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.FlowEditForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.WorkflowService;

import jakarta.validation.Valid;

@Controller
@RequestMapping("/workflow")
@PreAuthorize("hasRole('ADMIN')")
public class WorkflowController {

    private final WorkflowService workflowService;

    public WorkflowController(WorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @GetMapping
    public String list(Model model) {
        Map<String, List<ApprovalFlowStep>> stepsByType = new LinkedHashMap<>();
        for (ApprovalFlow flow : workflowService.findAll()) {
            stepsByType.put(flow.getType().name(), workflowService.findSteps(flow.getId()));
        }
        model.addAttribute("flows", workflowService.findAll());
        model.addAttribute("stepsByType", stepsByType);
        return "workflow/list";
    }

    @GetMapping("/{type}/edit")
    public String editForm(@PathVariable ApplicationType type, Model model) {
        ApprovalFlow flow = workflowService.getFlow(type);
        model.addAttribute("form", workflowService.toForm(type));
        prepareForm(model, flow);
        return "workflow/form";
    }

    @PostMapping("/{type}")
    public String update(@PathVariable ApplicationType type, @AuthenticationPrincipal OaUserDetails user,
                         @Valid @ModelAttribute("form") FlowEditForm form, BindingResult bindingResult,
                         Model model, RedirectAttributes redirectAttributes) {
        ApprovalFlow flow = workflowService.getFlow(type);
        prepareForm(model, flow);
        if (bindingResult.hasErrors()) {
            return "workflow/form";
        }
        try {
            workflowService.update(type, form, user.getId());
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
            return "workflow/form";
        }
        redirectAttributes.addFlashAttribute("success", "审批流程已更新，新提交的申请将按新流程流转");
        return "redirect:/workflow";
    }

    private void prepareForm(Model model, ApprovalFlow flow) {
        model.addAttribute("flow", flow);
        model.addAttribute("approverRoles", List.of(Role.MANAGER, Role.HR, Role.FINANCE, Role.ADMIN));
    }
}
