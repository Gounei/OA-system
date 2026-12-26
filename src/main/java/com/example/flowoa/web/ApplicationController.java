package com.example.flowoa.web;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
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
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.FulfillmentService;

@Controller
@RequestMapping("/applications")
public class ApplicationController {
    private final ApplicationService applicationService;
    private final FulfillmentService fulfillment;

    public ApplicationController(ApplicationService applicationService, FulfillmentService fulfillment) {
        this.applicationService = applicationService;
        this.fulfillment = fulfillment;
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

    @PostMapping("/{id}/withdraw")
    public String withdraw(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user,
                           @RequestParam Map<String, String> params, RedirectAttributes redirectAttributes) {
        applicationService.withdraw(id, user.getId());
        redirectAttributes.addFlashAttribute("success", "申请已撤回，相关待办已同步取消");
        return ApplicationOrigin.redirect(id, params);
    }

    @PostMapping("/{id}/remind")
    public String remind(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                         @RequestParam Long taskId, @RequestParam Map<String, String> params, RedirectAttributes flash) {
        applicationService.remind(id, user.getId(), taskId);
        flash.addFlashAttribute("success", "已提醒当前审批人");
        return ApplicationOrigin.redirect(id, params);
    }
}
