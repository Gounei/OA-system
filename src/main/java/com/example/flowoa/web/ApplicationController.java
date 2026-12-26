package com.example.flowoa.web;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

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
import com.example.flowoa.domain.ApprovalFlow;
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
    public String center(@RequestParam(required = false) ApplicationType type, Model model) {
        // 兼容工作台旧链接 /applications/new?type=LEAVE。
        if (type != null) {
            return "redirect:/applications/new/" + type.getSlug();
        }
        Map<ApplicationType, List<FlowStepView>> steps = new EnumMap<>(ApplicationType.class);
        for (ApprovalFlow flow : workflowService.findAll()) {
            if (flow.isEnabled()) {
                steps.put(flow.getType(), workflowService.getStepViews(flow.getType()));
            }
        }
        model.addAttribute("types", ApplicationType.values());
        model.addAttribute("stepsByType", steps);
        return "applications/index";
    }

    @GetMapping("/new/{slug}")
    public String createForm(@PathVariable String slug, Model model, RedirectAttributes redirectAttributes) {
        for (ApplicationType type : ApplicationType.values()) {
            if (type.getSlug().equals(slug)) {
                ApplicationForm form = new ApplicationForm();
                form.setType(type);
                form.setSubmissionId(java.util.UUID.randomUUID());
                model.addAttribute("form", form);
                return renderForm(model, type);
            }
        }
        redirectAttributes.addFlashAttribute("error", "未找到该申请类型，请重新选择");
        return "redirect:/applications/new";
    }

    @PostMapping({"/new", "/new/{slug}"})
    public String create(@AuthenticationPrincipal OaUserDetails user,
                         @PathVariable(required = false) String slug,
                         @Valid @ModelAttribute("form") ApplicationForm form, BindingResult bindingResult,
                         Model model, RedirectAttributes redirectAttributes) {
        ApplicationType type = form.getType();
        if (bindingResult.hasFieldErrors("type") || type == null || (slug != null && !slug.equals(type.getSlug()))) {
            redirectAttributes.addFlashAttribute("error", "申请类型有误，请重新选择");
            return "redirect:/applications/new";
        }
        if (bindingResult.hasErrors()) {
            return renderForm(model, type);
        }
        try {
            Long id = applicationService.submit(user.getId(), form);
            redirectAttributes.addFlashAttribute("success", "申请已提交，系统已通知第一级审批人");
            return "redirect:/applications/" + id;
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
            return renderForm(model, type);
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

    private String renderForm(Model model, ApplicationType type) {
        List<FlowStepView> steps = List.of();
        try {
            if (workflowService.getFlow(type).isEnabled()) {
                steps = workflowService.getStepViews(type);
            }
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
        }
        model.addAttribute("priorities", Priority.values());
        model.addAttribute("activeSteps", steps);
        return "applications/" + type.getSlug();
    }
}
