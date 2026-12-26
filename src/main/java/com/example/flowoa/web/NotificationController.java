package com.example.flowoa.web;

import java.time.LocalDateTime;
import java.util.List;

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

import com.example.flowoa.domain.Notification;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.repository.BulletinRepository;
import com.example.flowoa.service.BulletinService;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.NotificationService;

@Controller
@RequestMapping("/notifications")
public class NotificationController {
    private final NotificationService notificationService;
    private final BulletinService bulletins;

    public NotificationController(NotificationService notificationService, BulletinService bulletins) {
        this.notificationService = notificationService;
        this.bulletins = bulletins;
    }

    /** 消息、公告与制度共用列表。只有普通收件箱中的消息 ID 可参与批量已读。 */
    public record Item(Long messageId, String label, String title, String content, LocalDateTime createdAt,
                       boolean read, String link, String action, boolean notice) {
        static Item message(Notification n, BulletinRepository.Row row) {
            if (row != null) return publication(row, false, n);
            String link = n.getLink();
            boolean hasTarget = link != null && !link.equals("/notifications") && !link.equals("/bulletins");
            return new Item(n.getId(), n.getType().getLabel(), n.getTitle(), n.getContent(), n.getCreatedAt(), n.isRead(),
                    hasTarget ? "/notifications/" + n.getId() + "/open" : null, "查看详情", false);
        }

        static Item publication(BulletinRepository.Row row, boolean sent, Notification n) {
            String label = "NOTICE".equals(row.getKind()) ? "公告" : "制度";
            String description = sent ? row.getAudience() : row.getPublisherName() + " · " + row.getAudience();
            String action = "查看原文";
            if (sent) {
                if (row.getWithdrawnAt() != null) description += " · 已撤回";
                action = row.getSignatureRequired() ? "查看签收" : "查看阅读";
            } else if (row.getSignatureRequired()) {
                if (row.getSignedAt() == null) action = "阅读并签收";
                else description += " · 已签收";
            }
            return new Item(n == null ? null : n.getId(), label, row.getTitle(), description, row.getPublishedAt(),
                    n == null ? sent || row.getReadAt() != null : n.isRead(), "/bulletins/" + row.getId(), action, true);
        }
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
    public String list(@AuthenticationPrincipal OaUserDetails user, @ModelAttribute("filter") Filter filter,
                       @RequestParam(defaultValue = "messages") String scope,
                       @RequestParam(defaultValue = "all") String kind,
                       @RequestParam(defaultValue = "all") String state, Model model) {
        Page<Item> rows;
        boolean archive = "received".equals(scope) || "sent".equals(scope);
        if (archive) {
            // 直接从发布记录和收件快照读取，清理已读消息后仍能查阅原文、签收和追踪发布进度。
            var inbox = bulletins.inbox(user.getId(), scope, kind, state, filter.keyword(), filter.page());
            rows = inbox.rows().map(row -> Item.publication(row, inbox.sent(), null));
            model.addAttribute("inbox", inbox);
            model.addAttribute("scope", scope);
            model.addAttribute("filtered", !"all".equals(inbox.kind()) || !"all".equals(inbox.state()) || !inbox.keyword().isEmpty());
        } else {
            var messages = notificationService.page(user.getId(), filter.readFlag(), filter.type(), filter.keyword(), filter.page());
            var receipts = bulletins.receiptsFor(user.getId(), messages.getContent());
            rows = messages.map(n -> Item.message(n, !"BULLETIN".equals(n.getSourceType()) || n.getLink() == null ? null : receipts.get(n.getSourceId())));
            model.addAttribute("types", NotificationType.values());
            model.addAttribute("filtered", filter.filtered() || !"all".equals(filter.state()));
        }
        model.addAttribute("archive", archive);
        model.addAttribute("notifications", rows);
        model.addAttribute("pageNumbers", PageSupport.numbers(rows));
        model.addAttribute("hasUnread", !archive && rows.stream().anyMatch(n -> !n.read()));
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
