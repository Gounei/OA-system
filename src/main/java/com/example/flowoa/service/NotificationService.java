package com.example.flowoa.service;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Notification;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalChatRepository;
import com.example.flowoa.repository.NotificationRepository;

@Service
public class NotificationService {

    private static final int PAGE_SIZE = 8;
    private final CounterEvictions counters;
    private final NotificationRepository notificationRepository;

    private final ApprovalTaskRepository tasks;
    private final ApplicationEventPublisher events;

    public NotificationService(NotificationRepository notificationRepository, ApprovalTaskRepository tasks,
                               CounterEvictions counters, ApplicationEventPublisher events) {
        this.events = events;
        this.counters = counters;
        this.tasks = tasks;
        this.notificationRepository = notificationRepository;
    }

    @Transactional(readOnly = true)
    public Page<Notification> page(Long userId, boolean unreadOnly, int page) {
        return page(userId, unreadOnly ? Boolean.FALSE : null, null, "", page);
    }

    @Transactional(readOnly = true)
    public Page<Notification> page(Long userId, Boolean read, NotificationType type, String keyword, int page) {
        var request = PageRequest.of(Math.clamp(page, 0, Integer.MAX_VALUE / PAGE_SIZE), PAGE_SIZE);
        var term = "%" + keyword.toLowerCase(Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        var result = notificationRepository.inbox(userId, read, type, term, request);
        // 标为已读或清理后，筛选结果可能少了一页。
        if (result.isEmpty() && request.getPageNumber() > 0) {
            var last = PageRequest.of(Math.max(0, result.getTotalPages() - 1), PAGE_SIZE);
            return notificationRepository.inbox(userId, read, type, term, last);
        }
        return result;
    }

    @Transactional
    public int markRead(Long userId, List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > PAGE_SIZE
                || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new BusinessException("请在当前页选择要标为已读的消息");
        }
        int changed = notificationRepository.markRead(userId, ids.stream().distinct().toList());
        if (changed > 0) approvalsChanged(userId);
        return changed;
    }

    @Cacheable(cacheNames = CacheNames.UNREAD_COUNTS, key = "#userId")
    @Transactional(readOnly = true)
    public long unreadCount(Long userId) {
        return notificationRepository.countByRecipientIdAndReadFalse(userId);
    }

    @Transactional
    public String open(Long notificationId, Long userId) {
        Notification notification = notificationRepository.findByIdAndRecipientId(notificationId, userId)
                .orElseThrow(() -> new BusinessException("消息不存在或已被清理"));
        if (!notification.isRead()) {
            notification.setRead(true);
            notificationRepository.save(notification);
            if (notification.getApprovalTaskId() != null) approvalsChanged(userId);
            else counters.unread(userId);
        }
        return safeLink(notification.getLink());
    }

    @Transactional
    public void markAllRead(Long userId) {
        if (notificationRepository.markAllRead(userId) > 0) approvalsChanged(userId);
    }

    @Transactional
    public int clearRead(Long userId) {
        int deleted = notificationRepository.deleteAllRead(userId);
        if (deleted > 0) approvalsChanged(userId);
        return deleted;
    }

    // 只通知当前收件人的会话在事务提交后同步，不在事件里传递申请内容。
    void approvalsChanged(Long recipient) {
        counters.unread(recipient);
        events.publishEvent(new ChatUpdates.Change(0, recipient));
    }

    @Transactional
    public void notifyDecision(ApprovalTask task, String title, String content) {
        var app = task.getApplication();
        save(app.getApplicant(), title, content, NotificationType.APPROVAL, "/applications/" + app.getId(),
                ApprovalChatRepository.RESULT, app.getId(), task.getId());
    }

    /**
     * 为单个员工创建站内消息。
     */
    @Transactional
    public void notifyEmployee(Employee recipient, String title, String content, NotificationType type, String link) {
        save(recipient, title, content, type, link, "OTHER", null, null);
    }

    private void save(Employee recipient, String title, String content, NotificationType type, String link,
                      String source, Long sourceId, Long taskId) {
        if (recipient == null) return;
        Notification notification = new Notification();
        notification.source(source, sourceId, taskId);
        notification.setRecipient(recipient);
        notification.setTitle(truncate(title, 160));
        notification.setContent(truncate(content, 1000));
        notification.setType(type);
        notification.setLink(safeLink(link));
        notification.setRead(false);
        notificationRepository.save(notification);
        if (taskId != null) approvalsChanged(recipient.getId());
        else counters.unread(recipient.getId());
    }

    @Transactional
    public void notifyTaskCandidates(ApprovalTask task, List<Employee> recipients, String title, String content) {
        Long id = task.getApplication().getId();
        // 会签在激活时为每个签署人生成独立任务，不能把所有人关联到第一张票。
        var stage = task.isJoint() ? tasks.findByApplicationIdAndStepOrderOrderById(id, task.getStepOrder()) : List.of(task);
        for (Employee recipient : recipients) {
            var vote = task.isJoint() ? stage.stream().filter(t -> t.getApprover() != null
                    && t.getApprover().getId().equals(recipient.getId())).findFirst().orElseThrow() : task;
            save(recipient, title, content, NotificationType.TODO, "/applications/" + id, "APPLICATION", id, vote.getId());
        }
    }

    /** 拒绝、撤回等终止整单；会签、转交和正常通过只处理指定任务。旧数据没有任务号，按申请和收件人处理。 */
    @Transactional
    public Set<Long> closeTodos(ApprovalApplication application, Long taskId, Long recipientId, String result) {
        Set<Long> remaining = new HashSet<>();
        for (Notification notice : notificationRepository.approvalReminders(application.getId(), taskId)) {
            if (recipientId != null && !recipientId.equals(notice.getRecipient().getId())) {
                remaining.add(notice.getRecipient().getId());
                continue;
            }
            approvalsChanged(notice.getRecipient().getId());
            notice.setRead(true);
            notice.setType(NotificationType.APPROVAL);
            notice.setTitle(truncate(result + " · " + application.getTitle(), 160));
            notice.setContent("「" + application.getTitle() + "」" + result + "，无需再处理。");
            notice.setLink(null);
        }
        return remaining;
    }

    public String safeLink(String link) {
        if (link == null || link.isBlank()) {
            return "/notifications";
        }
        if (!link.startsWith("/") || link.startsWith("//")) {
            return "/notifications";
        }
        return link;
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    @Transactional
    public void workUpdate(Employee recipient, Long taskId, String title, String content, boolean removed) {
        var link = "/tasks/" + taskId;
        if (removed) {
            notificationRepository.closeTaskLinks(recipient.getId(), taskId);
            counters.unread(recipient.getId());
        }
        if (title != null && recipient.isEnabled()) {
            save(recipient, title, content, NotificationType.SYSTEM, removed ? "/tasks" : link,
                    removed ? "OTHER" : "TASK", removed ? null : taskId, null);
        }
    }
}
