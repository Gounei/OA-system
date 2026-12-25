package com.example.flowoa.web;

import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.domain.Notification;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.NotificationService;

@Controller
@RequestMapping("/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public String list(@AuthenticationPrincipal OaUserDetails user,
                       @RequestParam(defaultValue = "false") boolean unreadOnly,
                       @RequestParam(defaultValue = "0") int page, Model model) {
        Page<Notification> notifications = notificationService.page(user.getId(), unreadOnly, page);
        model.addAttribute("notifications", notifications);
        model.addAttribute("pageNumbers", PageSupport.numbers(notifications));
        model.addAttribute("unreadOnly", unreadOnly);
        return "notifications/list";
    }

    @GetMapping("/{id}/open")
    public String open(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user) {
        return "redirect:" + notificationService.open(id, user.getId());
    }

    @PostMapping("/read-all")
    public String readAll(@AuthenticationPrincipal OaUserDetails user, RedirectAttributes redirectAttributes) {
        notificationService.markAllRead(user.getId());
        redirectAttributes.addFlashAttribute("success", "全部消息已标记为已读");
        return "redirect:/notifications";
    }

    @PostMapping("/clear-read")
    public String clearRead(@AuthenticationPrincipal OaUserDetails user, RedirectAttributes redirectAttributes) {
        int count = notificationService.clearRead(user.getId());
        redirectAttributes.addFlashAttribute("success", count > 0 ? "已清理 " + count + " 条已读消息" : "暂无已读消息需要清理");
        return "redirect:/notifications";
    }
}
