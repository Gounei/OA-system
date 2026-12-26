package com.example.flowoa.web;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriUtils;

import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.WorkTaskService;
import com.example.flowoa.service.WorkTaskSources;

@Controller
@RequestMapping("/tasks")
public class WorkTaskController {
    private final WorkTaskService tasks;
    private final WorkTaskSources sources;

    public WorkTaskController(WorkTaskService tasks, WorkTaskSources sources) {
        this.tasks = tasks;
        this.sources = sources;
    }

    public record Filter(String key, String label) {}

    private static final List<Filter> FILTERS = List.of(new Filter("active", "未完成"), new Filter("open", "待开始"),
            new Filter("doing", "进行中"), new Filter("done", "已完成"), new Filter("cancelled", "已取消"));

    // 只传递白名单内的筛选字段。列表页码与详情中的进展页码独立，不接收任意返回地址。
    public record Selection(String scope, String state, String due, String keyword, Integer listPage) {
        public Selection {
            scope = "created".equals(scope) ? "created" : "mine";
            if ("late".equals(state)) due = "late"; // 兼容旧版逾期筛选链接
            String selected = state;
            if (FILTERS.stream().noneMatch(f -> f.key().equals(selected))) state = "active";
            if (due == null || !Set.of("today", "week", "late").contains(due)) due = "all";
            if ("late".equals(due) && ("done".equals(state) || "cancelled".equals(state))) due = "all";
            keyword = keyword == null ? "" : keyword.strip();
            if (keyword.codePointCount(0, keyword.length()) > 120) {
                keyword = keyword.substring(0, keyword.offsetByCodePoints(0, 120));
            }
            if (listPage != null) listPage = Math.clamp(listPage, 0, 1000000);
        }

        public boolean filtered() {
            return !"active".equals(state) || !"all".equals(due) || !keyword.isEmpty();
        }

        private String params() {
            return "?scope=" + scope + "&state=" + state + "&due=" + due
                    + "&keyword=" + UriUtils.encode(keyword, StandardCharsets.UTF_8);
        }

        public String listPath() {
            return "/tasks" + params() + "&page=" + listPage;
        }

        public String detailPath(Long id) {
            return "/tasks/" + id + (listPage == null ? "" : params() + "&listPage=" + listPage);
        }
    }

    @GetMapping
    public String list(@AuthenticationPrincipal OaUserDetails user, Model model,
                       @ModelAttribute("selection") Selection selection,
                       @RequestParam(defaultValue = "0") int page) {
        boolean mine = "mine".equals(selection.scope());
        var items = tasks.list(user.getId(), mine, selection.state(), selection.due(), selection.keyword(), page);
        if (items.isEmpty() && items.getTotalPages() > 0) {
            items = tasks.list(user.getId(), mine, selection.state(), selection.due(), selection.keyword(),
                    items.getTotalPages() - 1);
        }
        model.addAttribute("items", items);
        model.addAttribute("pages", PageSupport.numbers(items));
        model.addAttribute("filters", FILTERS);
        model.addAttribute("selection", new Selection(selection.scope(), selection.state(), selection.due(),
                selection.keyword(), items.getNumber()));
        model.addAttribute("today", LocalDate.now());
        return "tasks/list";
    }

    @GetMapping("/new")
    public String editor(@AuthenticationPrincipal OaUserDetails user, Model model, @RequestParam(required = false) LocalDate date,
                         @RequestParam(required = false) Long meetingId, @RequestParam(required = false) Long messageId,
                         @RequestParam(required = false) Long applicationId) {
        var form = new WorkTaskForm();
        form.setClientId(UUID.randomUUID().toString());
        form.setAssigneeId(user.getId());
        form.setMeetingId(meetingId);
        form.setMessageId(messageId);
        form.setApplicationId(applicationId);
        var now = LocalDateTime.now();
        var day = date != null && !date.isBefore(now.toLocalDate()) ? date : now.toLocalDate().plusDays(1);
        var due = day.atTime(18, 0);
        if (!due.isAfter(now)) due = now.plusHours(1).withSecond(0).withNano(0);
        form.setDueDate(due.toLocalDate().toString());
        form.setDueTime(due.toLocalTime().toString());
        var editor = sources.editor(user.getId(), form);
        form.setTitle(editor.origin().suggestion());
        model.addAttribute("form", form);
        return render(editor, model);
    }

    private String render(WorkTaskSources.Editor editor, Model model) {
        model.addAttribute("origin", editor.origin());
        model.addAttribute("people", editor.people());
        return "tasks/form";
    }

    @PostMapping
    public String create(@AuthenticationPrincipal OaUserDetails user, @ModelAttribute("form") WorkTaskForm form,
                         BindingResult binding, Model model, RedirectAttributes flash) {
        if (binding.hasErrors()) throw new BusinessException("请检查负责人和任务来源");
        try {
            Long id = tasks.create(user.getId(), form);
            flash.addFlashAttribute("success", "任务已创建");
            return "redirect:/tasks/" + id;
        } catch (BusinessException ex) {
            model.addAttribute("error", ex.getMessage());
            return render(sources.editor(user.getId(), form), model);
        }
    }

    @GetMapping("/{id}")
    public String detail(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                         @ModelAttribute("selection") Selection selection,
                         @RequestParam(defaultValue = "0") int page, Model model) {
        return renderDetail(tasks.detail(user.getId(), id, page), model);
    }

    private String renderDetail(WorkTaskService.Detail detail, Model model) {
        var task = detail.task();
        var form = new WorkTaskForm();
        form.setAssigneeId(task.getAssignee().getId());
        form.setDueDate(task.getDueAt().toLocalDate().toString());
        form.setDueTime(task.getDueAt().toLocalTime().toString());
        model.addAttribute("form", form);
        model.addAttribute("task", task);
        model.addAttribute("detail", detail);
        model.addAttribute("taskFlow", detail.flow());
        model.addAttribute("people", detail.people());
        model.addAttribute("pages", PageSupport.numbers(detail.history()));
        return "tasks/detail";
    }

    @PostMapping("/{id}")
    public String change(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                         @RequestParam long revision, @RequestParam String operation,
                         @RequestParam(defaultValue = "") String note, WorkTaskForm form,
                         @ModelAttribute("selection") Selection selection, Model model, RedirectAttributes flash) {
        try {
            tasks.change(user.getId(), id, revision, operation, note, form);
        } catch (BusinessException ex) {
            if (!"edit".equals(operation) && !"comment".equals(operation)) throw ex;
            // 重新查询会校验最新的参与人，转交后不能沿用旧页面的可见范围。
            var detail = tasks.detail(user.getId(), id, 0);
            if ("comment".equals(operation)) {
                model.addAttribute("progressDraft", note);
                model.addAttribute("progressError", detail.task().isActive()
                        ? revision != detail.task().getRevision() ? "任务有更新，请核对最新进展后重新提交。" : ex.getMessage()
                        : "任务已结束，以下内容未提交，可复制保存。");
                return renderDetail(detail, model);
            }
            if (!detail.creator() || !detail.task().isActive()) throw ex;
            model.addAttribute("editForm", form);
            model.addAttribute("stale", revision != detail.task().getRevision());
            model.addAttribute("error", ex.getMessage());
            return renderDetail(detail, model);
        }
        flash.addFlashAttribute("success", "任务已更新");
        return "redirect:" + selection.detailPath(id);
    }
}
