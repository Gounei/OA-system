package com.example.flowoa.web;

import java.util.List;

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

import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.NotificationService;

@Controller
@RequestMapping("/notifications")
public class NotificationController {
    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    public record Filter(String state, NotificationType type, String keyword, int page) {
        public boolean filtered() { return type != null || !keyword.isEmpty(); }

        Boolean readFlag() {
            return switch (state) {
                case "unread" -> false;
                case "read" -> true;
                default -> null;
            };
        }

        String back(RedirectAttributes flash) {
            if (!state.equals("all")) flash.addAttribute("state", state);
            if (type != null) flash.addAttribute("type", type.name());
            if (!keyword.isEmpty()) flash.addAttribute("keyword", keyword);
            if (page > 0) flash.addAttribute("page", page);
            return "redirect:/notifications";
        }
    }

    @ModelAttribute(value = "filter", binding = false)
    public Filter filter(@RequestParam(defaultValue = "false") boolean unreadOnly,
                         @RequestParam(defaultValue = "") String state,
                         @RequestParam(required = false) NotificationType type,
                         @RequestParam(defaultValue = "") String keyword,
                         @RequestParam(defaultValue = "0") int page) {
        String selected = switch (state) {
            case "unread", "read", "all" -> state;
            default -> unreadOnly ? "unread" : "all";
        };
        var text = keyword.strip();
        if (text.codePointCount(0, text.length()) > 80) text = text.substring(0, text.offsetByCodePoints(0, 80));
        return new Filter(selected, type, text, Math.max(0, page));
    }

    @GetMapping
    public String list(@AuthenticationPrincipal OaUserDetails user, @ModelAttribute("filter") Filter filter, Model model) {
        var rows = notificationService.page(user.getId(), filter.readFlag(), filter.type(), filter.keyword(), filter.page());
        model.addAttribute("notifications", rows);
        model.addAttribute("pageNumbers", PageSupport.numbers(rows));
        model.addAttribute("types", NotificationType.values());
        model.addAttribute("hasUnread", rows.stream().anyMatch(n -> !n.isRead()));
        return "notifications/list";
    }

    @GetMapping("/{id}/open")
    public String open(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user) {
        return "redirect:" + notificationService.open(id, user.getId());
    }

    @PostMapping("/read")
    public String read(@AuthenticationPrincipal OaUserDetails user, @RequestParam(required = false) List<Long> ids,
                       @ModelAttribute("filter") Filter filter, RedirectAttributes flash) {
        try {
            int updated = notificationService.markRead(user.getId(), ids);
            flash.addFlashAttribute("success", updated > 0 ? "已将 " + updated + " 条消息标为已读" : "所选消息已处理或已清理");
        } catch (BusinessException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return filter.back(flash);
    }

    @PostMapping("/read-all")
    public String readAll(@AuthenticationPrincipal OaUserDetails user, @ModelAttribute("filter") Filter filter,
                          RedirectAttributes flash) {
        notificationService.markAllRead(user.getId());
        flash.addFlashAttribute("success", "全部消息已标记为已读");
        return filter.back(flash);
    }

    @PostMapping("/clear-read")
    public String clearRead(@AuthenticationPrincipal OaUserDetails user, @ModelAttribute("filter") Filter filter,
                            RedirectAttributes flash) {
        int count = notificationService.clearRead(user.getId());
        flash.addFlashAttribute("success", count > 0 ? "已清理 " + count + " 条已读消息" : "暂无已读消息需要清理");
        return filter.back(flash);
    }
}
