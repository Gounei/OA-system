package com.example.flowoa.web;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.Priority;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.FlowStepView;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.WorkflowService;

import jakarta.validation.Valid;

@Controller
@RequestMapping("/applications")
public class ApplicationController {

    private final ApplicationService applicationService;
    private final WorkflowService workflowService;

    public ApplicationController(ApplicationService applicationService, WorkflowService workflowService) {
        this.applicationService = applicationService;
        this.workflowService = workflowService;
    }

    @GetMapping
    public String list(@AuthenticationPrincipal OaUserDetails user,
                       @RequestParam(defaultValue = "mine") String scope,
                       @RequestParam(required = false) ApplicationStatus status,
                       @RequestParam(required = false) ApplicationType type,
                       @RequestParam(required = false) String keyword,
                       @RequestParam(defaultValue = "0") int page, Model model) {
        boolean canViewAll = user.getRole() == Role.ADMIN || user.getRole() == Role.HR;
        String normalizedScope = canViewAll && "all".equals(scope) ? "all" : "mine";
        Page<ApprovalApplication> applications = applicationService.search(
                user.getId(), normalizedScope, status, type, keyword, page);
        model.addAttribute("applications", applications);
        model.addAttribute("pageNumbers", PageSupport.numbers(applications));
        model.addAttribute("scope", normalizedScope);
        model.addAttribute("canViewAll", canViewAll);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("selectedType", type);
        model.addAttribute("keyword", keyword == null ? "" : keyword);
        model.addAttribute("statuses", ApplicationStatus.values());
        model.addAttribute("types", ApplicationType.values());
        return "applications/list";
    }

    @GetMapping("/new")
    public String createForm(@RequestParam(required = false) ApplicationType type, Model model) {
        ApplicationForm form = new ApplicationForm();
        form.setType(type == null ? ApplicationType.LEAVE : type);
        form.setPriority(Priority.NORMAL);
        model.addAttribute("form", form);
        prepareForm(model, form.getType());
        return "applications/form";
    }

    @PostMapping("/new")
    public String create(@AuthenticationPrincipal OaUserDetails user,
                         @Valid @ModelAttribute("form") ApplicationForm form, BindingResult bindingResult,
                         Model model, RedirectAttributes redirectAttributes) {
        prepareForm(model, form.getType());
        if (bindingResult.hasErrors()) {
            return "applications/form";
        }
        try {
            Long id = applicationService.submit(user.getId(), form);
            redirectAttributes.addFlashAttribute("success", "申请已提交，系统已通知第一级审批人");
            return "redirect:/applications/" + id;
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
            return "applications/form";
        }
    }

    @GetMapping("/{id}")
    public String detail(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user, Model model) {
        model.addAttribute("view", applicationService.detail(id, user.getId()));
        return "applications/detail";
    }

    @PostMapping("/{id}/withdraw")
    public String withdraw(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user,
                           RedirectAttributes redirectAttributes) {
        applicationService.withdraw(id, user.getId());
        redirectAttributes.addFlashAttribute("success", "申请已撤回，相关待办已同步取消");
        return "redirect:/applications/" + id;
    }

    private void prepareForm(Model model, ApplicationType selectedType) {
        Map<String, String> flowHints = new HashMap<>();
        List<FlowStepView> activeSteps = List.of();
        for (ApplicationType type : ApplicationType.values()) {
            try {
                List<FlowStepView> steps = workflowService.getStepViews(type);
                flowHints.put(type.name(), steps.stream()
                        .map(step -> step.getStepName() + "~" + step.getApproverLabel())
                        .collect(Collectors.joining("|")));
                if (type == selectedType) {
                    activeSteps = steps;
                }
            } catch (BusinessException exception) {
                flowHints.put(type.name(), "");
            }
        }
        model.addAttribute("types", ApplicationType.values());
        model.addAttribute("priorities", Priority.values());
        model.addAttribute("flowHints", flowHints);
        model.addAttribute("activeSteps", activeSteps);
    }
}
