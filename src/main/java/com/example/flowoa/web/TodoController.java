package com.example.flowoa.web;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.TodoRepository.Criteria;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.EventService;
import com.example.flowoa.service.TodoService;
import com.example.flowoa.service.WorkTaskService;

@Controller
public class TodoController {
    private final TodoService todos;
    private final WorkTaskService tasks;
    private final EventService events;

    public TodoController(TodoService todos, WorkTaskService tasks, EventService events) {
        this.todos = todos;
        this.tasks = tasks;
        this.events = events;
    }

    // 只从本站的筛选参数构建地址，操作后不接受任意返回 URL。
    public record View(String kind, String q, String focus, String sort, Integer page) {
        public View {
            if (kind == null || !kind.matches("[a-z]{1,12}")) kind = "all";
            page = page == null || page < 0 ? 0 : page;
            var criteria = new Criteria(q, focus, sort);
            q = criteria.keyword();
            focus = criteria.focus();
            sort = criteria.sort();
        }

        public String url(String category, int index, String selection) {
            return "/todos?" + filters(category, index, selection, "page");
        }

        public String target(TodoService.Item item, boolean queue) {
            String context = "source=todos&" + filters(kind, page, focus, "todoPage");
            if (queue) return "/approvals?selected=" + item.id() + "&" + context;
            return switch (item.kind()) {
                case "approval" -> "/applications/" + item.id() + "?" + context;
                case "receipt", "seal" -> "/applications/" + item.id() + "?" + context + "#execution";
                default -> item.url();
            };
        }

        private String filters(String category, int index, String selection, String pageField) {
            String url = "kind=" + category;
            if (index > 0) url += "&" + pageField + "=" + index;
            if (!q.isEmpty()) url += "&q=" + URLEncoder.encode(q, StandardCharsets.UTF_8);
            if (!"all".equals(selection)) url += "&focus=" + selection;
            if (!"priority".equals(sort)) url += "&sort=" + sort;
            return url;
        }
    }

    @GetMapping("/todos")
    public String inbox(@AuthenticationPrincipal OaUserDetails user, @ModelAttribute("view") View view, Model model) {
        var criteria = new Criteria(view.q(), view.focus(), view.sort());
        var inbox = todos.inbox(user, view.kind(), view.page(), criteria);
        model.addAttribute("todoCount", inbox.summary().total());
        model.addAttribute("filters", inbox.filters());
        model.addAttribute("selected", inbox.selected());
        model.addAttribute("items", inbox.items());
        model.addAttribute("actions", inbox.actions());
        model.addAttribute("narrowed", criteria.narrowed());
        model.addAttribute("pages", PageSupport.numbers(inbox.items()));
        return "todos";
    }

    @PostMapping("/todos/{source}/{id}")
    public String handle(@AuthenticationPrincipal OaUserDetails user, @PathVariable String source, @PathVariable Long id,
                         @RequestParam long revision, @RequestParam String operation,
                         @ModelAttribute("view") View view, RedirectAttributes flash) {
        try {
            if ("task".equals(source) && "complete".equals(operation)) {
                if (!todos.canCompleteDirectly(user.getId(), id)) throw new BusinessException("请在任务详情中核对当前进度");
                tasks.change(user.getId(), id, revision, "complete", "", null);
                flash.addFlashAttribute("success", "任务已完成");
            } else if ("invitation".equals(source)) {
                events.replyFromInbox(id, user.getId(), revision, operation);
                flash.addFlashAttribute("success", "ACCEPTED".equals(operation) ? "已接受邀请" : "已拒绝邀请");
            } else {
                throw new BusinessException("请从待办详情办理该事项");
            }
        } catch (BusinessException ex) {
            flash.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:" + view.url(view.kind(), view.page(), view.focus());
    }
}
