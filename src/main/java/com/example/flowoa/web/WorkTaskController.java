package com.example.flowoa.web;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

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

    @GetMapping
    public String list(@AuthenticationPrincipal OaUserDetails user, Model model,
                       @RequestParam(defaultValue = "mine") String scope,
                       @RequestParam(defaultValue = "active") String state,
                       @RequestParam(defaultValue = "") String keyword,
                       @RequestParam(defaultValue = "0") int page) {
        var filters = List.of(new Filter("active", "未完成"), new Filter("doing", "进行中"),
                new Filter("late", "已逾期"), new Filter("done", "已完成"), new Filter("cancelled", "已取消"));
        var selected = filters.stream().filter(f -> f.key().equals(state)).findFirst().orElse(filters.getFirst());
        var mine = !"created".equals(scope);
        String query = keyword.length() > 120 ? keyword.substring(0, 120) : keyword.strip();
        var items = tasks.list(user.getId(), mine, selected.key(), query, page);
        if (items.isEmpty() && page > 0) items = tasks.list(user.getId(), mine, selected.key(), query, 0);
        model.addAttribute("items", items);
        model.addAttribute("pages", PageSupport.numbers(items));
        model.addAttribute("filters", filters);
        model.addAttribute("scope", mine ? "mine" : "created");
        model.addAttribute("state", selected.key());
        model.addAttribute("keyword", query);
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
                         @RequestParam(defaultValue = "0") int page, Model model) {
        var detail = tasks.detail(user.getId(), id, page);
        var task = detail.task();
        var form = new WorkTaskForm();
        form.setAssigneeId(task.getAssignee().getId());
        form.setDueDate(task.getDueAt().toLocalDate().toString());
        form.setDueTime(task.getDueAt().toLocalTime().toString());
        model.addAttribute("form", form);
        model.addAttribute("task", task);
        model.addAttribute("detail", detail);
        model.addAttribute("people", detail.people());
        model.addAttribute("pages", PageSupport.numbers(detail.history()));
        return "tasks/detail";
    }

    @PostMapping("/{id}")
    public String change(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                         @RequestParam long revision, @RequestParam String operation,
                         @RequestParam(defaultValue = "") String note, WorkTaskForm form, RedirectAttributes flash) {
        tasks.change(user.getId(), id, revision, operation, note, form);
        flash.addFlashAttribute("success", "任务已更新");
        return "redirect:/tasks/" + id;
    }
}
