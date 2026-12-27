package com.example.flowoa.web;

import java.beans.PropertyEditorSupport;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalFlow;
import com.example.flowoa.domain.Priority;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.FlowStepView;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.RequestDocuments;
import com.example.flowoa.service.RequestRules;
import com.example.flowoa.service.RoutePlan;
import com.example.flowoa.service.WorkflowService;

import jakarta.validation.Valid;

@Controller
@RequestMapping("/applications")
public class ApplicationFormController {
    private final ApplicationService applicationService;
    private final WorkflowService workflowService;
    private final RequestDocuments documents;
    private final RequestRules rules;
    private final ApprovalApplicationRepository applications;
    private final EmployeeRepository employees;
    private final EventEditor eventEditor;

    public ApplicationFormController(ApplicationService applicationService,
            WorkflowService workflowService, RequestDocuments documents, RequestRules rules,
            ApprovalApplicationRepository applications, EmployeeRepository employees, EventEditor eventEditor) {
        this.eventEditor = eventEditor;
        this.applicationService = applicationService;
        this.workflowService = workflowService;
        this.documents = documents;
        this.rules = rules;
        this.applications = applications;
        this.employees = employees;
    }

    @InitBinder("form")
    void prepare(WebDataBinder binder) {
        binder.setAutoGrowCollectionLimit(32);
        // 普通数字转换会合并内嵌空格、接受科学计数法，草稿和正式提交都要保留原始金额的语义。
        binder.registerCustomEditor(BigDecimal.class, "amount", new PropertyEditorSupport() {
            @Override
            public void setAsText(String text) {
                if (text == null || text.isBlank()) {
                    setValue(null);
                    return;
                }
                String value = text.strip();
                if (!value.matches("-?[0-9]{1,10}(\\.[0-9]{0,2})?")) {
                    throw new IllegalArgumentException("金额格式有误");
                }
                setValue(new BigDecimal(value));
            }
        });
    }

    @GetMapping("/new")
    public String center(@RequestParam(required = false) ApplicationType type, Model model,
                         @AuthenticationPrincipal OaUserDetails user) {
        model.addAttribute("drafts", documents.list(user.getId(), 0));
        // 兼容工作台旧链接 /applications/new?type=LEAVE。
        if (type != null) {
            return "redirect:/applications/new/" + type.getSlug();
        }
        Map<ApplicationType, List<FlowStepView>> steps = new EnumMap<>(ApplicationType.class);
        for (ApprovalFlow flow : workflowService.findAll()) {
            if (flow.isEnabled()) {
                steps.put(flow.getType(), workflowService.getStepViews(flow));
            }
        }
        model.addAttribute("types", ApplicationType.values());
        model.addAttribute("stepsByType", steps);
        return "applications/index";
    }

    @GetMapping("/new/{slug}")
    public String createForm(@PathVariable String slug, Model model, RedirectAttributes redirectAttributes,
                             @RequestParam(required = false) LocalDate date,
                             @RequestParam(required = false) Long tripId,
                             @AuthenticationPrincipal OaUserDetails user) {
        for (ApplicationType type : ApplicationType.values()) {
            if (type.getSlug().equals(slug)) {
                if (type == ApplicationType.ROOM) return eventEditor.create(user.getId(), date, true, true, model);
                ApplicationForm form = new ApplicationForm();
                form.setType(type);
                if (type.requiresPeriod() && date != null) {
                    form.setStartDate(date);
                    form.setEndDate(date);
                }
                if (type == ApplicationType.EXPENSE) form.setTripId(tripId);
                form.setSubmissionId(java.util.UUID.randomUUID());
                model.addAttribute("form", form);
                return renderForm(model, type, user);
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
        if (type == ApplicationType.ROOM) return "redirect:/applications/new/room";
        if (bindingResult.hasErrors()) {
            model.addAttribute("formError", "请检查填写内容");
            return renderForm(model, type, user);
        }
        try {
            Long id = applicationService.submit(user.getId(), form);
            redirectAttributes.addFlashAttribute("success", "申请已提交");
            return "redirect:/applications/" + id;
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
            return renderForm(model, type, user);
        }
    }

    private String renderForm(Model model, ApplicationType type, OaUserDetails user) {
        ApplicationForm form = (ApplicationForm) model.getAttribute("form");
        model.addAttribute("unsaved", model.containsAttribute("formError"));
        model.addAttribute("savedFiles", documents.draftFiles(user.getId(), form.getSubmissionId()));
        if (form.getPreviousId() != null && applications.findById(form.getPreviousId())
                .filter(a -> a.getApplicant().getId().equals(user.getId())).isPresent()) {
            var previous = applicationService.detail(form.getPreviousId(), user.getId());
            model.addAttribute("feedback", previous.getRejectedTask());
        }
        if (type == ApplicationType.EXPENSE) {
            model.addAttribute("trips", applications.findByApplicantIdAndTypeAndStatusOrderByCompletedAtDesc(
                    user.getId(), ApplicationType.TRIP, ApplicationStatus.APPROVED));
        }
        List<FlowStepView> steps = List.of();
        try {
            var flow = workflowService.getFlow(type);
            model.addAttribute("currentVersion", flow.getRevision());
            model.addAttribute("threshold", RoutePlan.number(flow.getThresholdValue()));
            var ids = form.getCcIds();
            model.addAttribute("people", ids == null || ids.isEmpty() ? List.of() :
                    employees.findByEnabledTrueAndIdInAndIdNot(ids.stream().limit(20).toList(), user.getId()));
            if (flow.isEnabled()) {
                steps = workflowService.getStepViews(flow);
            }
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
        }
        // 校验失败时浏览器不能回填文件控件，草稿中已有的附件仍可用。
        if (model.containsAttribute("formError") && form.getFiles().stream().anyMatch(file -> file != null && !file.isEmpty())) {
            model.addAttribute("reselectFiles", true);
        }
        model.addAttribute("priorities", Priority.values());
        model.addAttribute("activeSteps", steps);
        return "applications/" + type.getSlug();
    }

    @GetMapping("/drafts")
    public String drafts(@AuthenticationPrincipal OaUserDetails user, @RequestParam(defaultValue = "0") int page,
                         Model model) {
        model.addAttribute("items", documents.list(user.getId(), page));
        return "applications/drafts";
    }

    @PostMapping("/drafts")
    public String saveDraft(@AuthenticationPrincipal OaUserDetails user,
                            @ModelAttribute("form") ApplicationForm form, BindingResult result,
                            Model model, RedirectAttributes flash) {
        if (form.getType() == ApplicationType.ROOM) return "redirect:/applications/new/room";
        if (form.getType() == null || result.hasFieldErrors("type")) return "redirect:/applications/new";
        try {
            if (form.getAmount() != null && form.getAmount().signum() <= 0) {
                result.rejectValue("amount", "amount.positive", "金额必须大于 0");
            }
            if (result.hasErrors()) throw new BusinessException("请检查草稿中的日期与金额格式");
            documents.save(user.getId(), form);
            flash.addFlashAttribute("success", "已保存至草稿箱");
            return "redirect:/applications/drafts";
        } catch (BusinessException e) {
            model.addAttribute("formError", e.getMessage());
            return renderForm(model, form.getType(), user);
        }
    }

    @GetMapping("/drafts/{key}")
    public String resume(@AuthenticationPrincipal OaUserDetails user, @PathVariable UUID key, Model model) {
        return edit(documents.resume(user.getId(), key), user, model);
    }

    @PostMapping("/drafts/{key}/delete")
    public String discard(@AuthenticationPrincipal OaUserDetails user, @PathVariable UUID key,
                          @RequestParam long version, RedirectAttributes flash) {
        documents.discard(user.getId(), key, version);
        flash.addFlashAttribute("success", "草稿已删除");
        return "redirect:/applications/drafts";
    }

    @GetMapping("/{id}/revise")
    public String revise(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id, Model model) {
        var form = rules.revise(id, user.getId());
        if (form.getType() == ApplicationType.ROOM) {
            return eventEditor.revise(user.getId(), form, model);
        }
        return edit(form, user, model);
    }

    private String edit(ApplicationForm form, OaUserDetails user, Model model) {
        model.addAttribute("form", form);
        return renderForm(model, form.getType(), user);
    }
}
