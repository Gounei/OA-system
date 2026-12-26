package com.example.flowoa.web;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;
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
import org.springframework.web.util.UriComponentsBuilder;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalFlow;
import com.example.flowoa.domain.Priority;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.FlowStepView;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApplicationFileRepository;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalRouting;
import com.example.flowoa.service.CopyService;
import com.example.flowoa.service.ExecutionService;
import com.example.flowoa.service.FulfillmentService;
import com.example.flowoa.service.RequestDocuments;
import com.example.flowoa.service.RequestRules;
import com.example.flowoa.service.RoutePlan;
import com.example.flowoa.service.WorkflowService;

import jakarta.validation.Valid;

@Controller
@RequestMapping("/applications")
public class ApplicationController {

    private final ApplicationService applicationService;
    private final WorkflowService workflowService;

    private final RequestDocuments documents;
    private final RequestRules rules;
    private final ExecutionService execution;
    private final FulfillmentService fulfillment;
    private final EmployeeRepository employees;
    private final ApprovalApplicationRepository applications;
    private final ApplicationFileRepository files;
    private final ApprovalRouting routing;
    private final CopyService copies;

    public ApplicationController(ApplicationService applicationService, WorkflowService workflowService,
            RequestDocuments documents, RequestRules rules, ApprovalApplicationRepository applications,
            ApplicationFileRepository files, ExecutionService execution, EmployeeRepository employees,
            ApprovalRouting routing, CopyService copies, FulfillmentService fulfillment) {
        this.fulfillment = fulfillment;
        this.routing = routing;
        this.copies = copies;
        this.execution = execution;
        this.employees = employees;
        this.documents = documents;
        this.rules = rules;
        this.applications = applications;
        this.files = files;
        this.applicationService = applicationService;
        this.workflowService = workflowService;
    }

    @InitBinder("form")
    void prepare(WebDataBinder binder) {
        binder.setAutoGrowCollectionLimit(32);
    }

    public record Period(String key, String label, String start, String end) {}

    private List<Period> periods() {
        var today = LocalDate.now();
        var first = today.withDayOfMonth(1);
        return List.of(
                new Period("any", "不限", "", ""),
                new Period("today", "今天", today.toString(), today.toString()),
                new Period("week", "近 7 天", today.minusDays(6).toString(), today.toString()),
                new Period("month", "本月", first.toString(), today.toString()),
                new Period("previous", "上月", first.minusMonths(1).toString(), first.minusDays(1).toString()));
    }

    /** 保留可分享的筛选条件。返回链接始终由固定的申请路径和白名单参数构造。 */
    public record ListFilter(String scope, ApplicationStatus status, ApplicationType type, String keyword,
                             String from, String to, Integer page) {
        ListFilter normalized(boolean canViewAll, Period period) {
            String start = period == null ? clean(from) : period.start();
            String end = period == null ? clean(to) : period.end();
            return new ListFilter(canViewAll && "all".equals(scope) ? "all" : "mine",
                    status, type, clean(keyword), start, end, page == null ? 0 : Math.max(page, 0));
        }

        private String clean(String value) { return value == null ? "" : value.strip(); }

        private LocalDate date(String value) {
            if (value.isEmpty()) return null;
            if (value.length() != 10 || value.startsWith("0000")) {
                throw new DateTimeParseException("Invalid date", value, 0);
            }
            return LocalDate.parse(value);
        }

        public boolean isFiltered() {
            return !from.isEmpty() || !to.isEmpty() || status != null || type != null || !keyword.isEmpty();
        }

        public String listUrl(String target, int number) {
            return url(null, target, number);
        }

        public String detailUrl(Long id, int number) {
            return url(id, scope, number);
        }

        private String url(Long id, String target, int number) {
            var link = UriComponentsBuilder.fromPath("/applications");
            if (id != null) link.pathSegment(id.toString());
            if ("all".equals(target)) link.queryParam("scope", "all");
            if (type != null) link.queryParam("type", type.name());
            if (status != null) link.queryParam("status", status.name());
            if (!keyword.isEmpty()) link.queryParam("keyword", "{keyword}");
            if (!from.isEmpty()) link.queryParam("from", "{from}");
            if (!to.isEmpty()) link.queryParam("to", "{to}");
            if (number > 0) link.queryParam("page", number);
            return link.encode().buildAndExpand(Map.of("keyword", keyword, "from", from, "to", to)).toUriString();
        }
    }

    @GetMapping
    public String list(@AuthenticationPrincipal OaUserDetails user,
                       @ModelAttribute("query") ListFilter query,
                       @RequestParam(defaultValue = "") String period, Model model) {
        boolean canViewAll = user.getRole().isCompanyApplications();
        var shortcuts = periods();
        model.addAttribute("shortcuts", shortcuts);
        var preset = shortcuts.stream().filter(p -> p.key().equals(period)).findFirst().orElse(null);
        var filter = query.normalized(canViewAll, preset);
        Page<ApprovalApplication> items = Page.empty();
        try {
            var start = filter.date(filter.from());
            var end = filter.date(filter.to());
            if (start != null && end != null && end.isBefore(start)) {
                model.addAttribute("dateError", "结束日期不能早于开始日期");
            } else {
                items = applicationService.search(user.getId(), filter.scope(), filter.status(), filter.type(),
                        filter.keyword(), start, end, filter.page());
            }
        } catch (DateTimeParseException invalid) {
            model.addAttribute("dateError", "请输入有效的提交日期，例如 2027-01-05");
        }
        model.addAttribute("stages", applicationService.currentSteps(items.getContent()));
        model.addAttribute("applications", items);
        model.addAttribute("fulfillment", fulfillment.summarize(items.getContent()));
        model.addAttribute("pageNumbers", PageSupport.numbers(items));
        model.addAttribute("filter", filter);
        model.addAttribute("canViewAll", canViewAll);
        model.addAttribute("statuses", ApplicationStatus.values());
        model.addAttribute("types", ApplicationType.values());
        return "applications/list";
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
        if (bindingResult.hasErrors()) {
            model.addAttribute("formError", "请检查表单中的日期、金额和必填项。新附件需重新选择。");
            return renderForm(model, type, user);
        }
        try {
            Long id = applicationService.submit(user.getId(), form);
            redirectAttributes.addFlashAttribute("success", "申请已提交，系统已通知第一级审批人");
            return "redirect:/applications/" + id;
        } catch (BusinessException exception) {
            boolean reselect = form.getFiles().stream().anyMatch(file -> file != null && !file.isEmpty());
            model.addAttribute("formError", exception.getMessage() + (reselect ? "。新附件需重新选择。" : ""));
            return renderForm(model, type, user);
        }
    }

    @GetMapping("/{id}")
    public String detail(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user,
                         @ModelAttribute("query") ListFilter query, Model model) {
        var view = applicationService.detail(id, user.getId());
        var filter = query.normalized(user.getRole().isCompanyApplications(), null);
        model.addAttribute("backToList", filter.listUrl(filter.scope(), filter.page()));
        var app = view.getApplication();
        boolean owner = app.getApplicant().getId().equals(user.getId());
        model.addAttribute("view", view);
        model.addAttribute("owner", owner);
        view.getTasks().stream().filter(t -> !t.isExtra() && t.getId().equals(view.getActionableTaskId()))
                .findFirst().ifPresent(t -> model.addAttribute("signers", routing.additionalCandidates(t, view.getTasks())));
        if (owner || view.getActionableTaskId() != null) {
            var records = copies.recipients(id);
            var excluded = new java.util.HashSet<Long>();
            excluded.add(app.getApplicant().getId());
            excluded.add(user.getId());
            records.forEach(c -> excluded.add(c.getRecipientId()));
            model.addAttribute("ccRecords", records);
            model.addAttribute("people", employees.directory().stream()
                    .filter(e -> !excluded.contains(e.getId())).toList());
        } else {
            var sent = copies.sentBy(id, user.getId());
            if (!sent.isEmpty()) {
                model.addAttribute("ccRecords", sent);
                model.addAttribute("people", List.of());
            }
        }
        ExecutionService.Progress progress = null;
        if (app.getStatus() == ApplicationStatus.APPROVED && (app.getType() == ApplicationType.PROCUREMENT
                || app.getType() == ApplicationType.SEAL)) {
            progress = execution.progress(app, employees.findById(user.getId()).orElseThrow());
            model.addAttribute("progress", progress);
        }
        model.addAttribute("fulfillment", fulfillment.describe(app, progress));
        if ((owner && app.getType() == ApplicationType.TRIP) ||
                ((owner || view.isCanReadFiles()) && app.getTripId() != null)) {
            model.addAttribute("tripSummary", execution.tripSummary(app));
        }
        var data = documents.decode(app.getBusinessData());
        if (!view.isCanReadFiles()) data.getLines().forEach(line -> line.setInvoice(null));
        model.addAttribute("data", data);
        model.addAttribute("files", view.isCanReadFiles() ? files.findAllByApplicationIdOrderById(id) : List.of());
        if (owner) {
            model.addAttribute("revision", applications.findByPreviousId(id).orElse(null));
            if (app.getType() == ApplicationType.TRIP) {
                var related = applications.findByTripIdOrderByCreatedAtDesc(id);
                model.addAttribute("related", related);
                model.addAttribute("relatedFulfillment", fulfillment.summarize(related));
            }
            view.getTasks().stream().filter(task -> task.getStatus() == TaskStatus.PENDING)
                    .findFirst().ifPresent(task -> {
                        model.addAttribute("currentTask", task);
                        model.addAttribute("canRemind", task.getRemindedAt() == null
                                || !task.getRemindedAt().plusMinutes(30).isAfter(LocalDateTime.now()));
                    });
        }
        return "applications/detail";
    }

    @PostMapping("/{id}/withdraw")
    public String withdraw(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user,
                           RedirectAttributes redirectAttributes) {
        applicationService.withdraw(id, user.getId());
        redirectAttributes.addFlashAttribute("success", "申请已撤回，相关待办已同步取消");
        return "redirect:/applications/" + id;
    }

    private String renderForm(Model model, ApplicationType type, OaUserDetails user) {
        ApplicationForm form = (ApplicationForm) model.getAttribute("form");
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
            model.addAttribute("people", employees.directory().stream()
                    .filter(e -> !e.getId().equals(user.getId())).toList());
            if (flow.isEnabled()) {
                steps = workflowService.getStepViews(flow);
            }
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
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
        if (form.getType() == null || result.hasFieldErrors("type")) return "redirect:/applications/new";
        try {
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
        return edit(rules.revise(id, user.getId()), user, model);
    }

    private String edit(ApplicationForm form, OaUserDetails user, Model model) {
        model.addAttribute("form", form);
        return renderForm(model, form.getType(), user);
    }

    @PostMapping("/{id}/remind")
    public String remind(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                         @RequestParam Long taskId, RedirectAttributes flash) {
        applicationService.remind(id, user.getId(), taskId);
        flash.addFlashAttribute("success", "已提醒当前审批人");
        return "redirect:/applications/" + id;
    }

    @GetMapping("/ledger")
    public String ledger(@AuthenticationPrincipal OaUserDetails user, @RequestParam(defaultValue = "false") boolean seal,
                         @RequestParam(defaultValue = "0") int page, Model model) {
        var actor = employees.findById(user.getId()).orElseThrow();
        var items = execution.ledger(user.getId(), seal, page);
        model.addAttribute("items", items);
        model.addAttribute("fulfillment", fulfillment.summarize(items.getContent()));
        model.addAttribute("seal", seal);
        model.addAttribute("custodian", execution.isCustodian(actor.getUsername()));
        return "applications/ledger";
    }

    @PostMapping("/{id}/record")
    public String record(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user, @RequestParam int line,
                         @RequestParam int quantity, @RequestParam String reference,
                         @RequestParam(required = false) String version, RedirectAttributes flash) {
        execution.register(user.getId(), id, line, quantity, reference, version);
        flash.addFlashAttribute("success", "已记录办理结果");
        return "redirect:/applications/" + id + "#execution";
    }
}
