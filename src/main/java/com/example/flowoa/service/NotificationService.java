package com.example.flowoa.service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Notification;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.NotificationRepository;

@Service
public class NotificationService {

    private final NotificationRepository notificationRepository;

    public NotificationService(NotificationRepository notificationRepository) {
        this.notificationRepository = notificationRepository;
    }

    @Transactional(readOnly = true)
    public Page<Notification> page(Long userId, boolean unreadOnly, int page) {
        PageRequest request = PageRequest.of(Math.max(page, 0), 8);
        if (unreadOnly) {
            return notificationRepository.findByRecipientIdAndReadFalseOrderByCreatedAtDesc(userId, request);
        }
        return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(userId, request);
    }

    @Cacheable(cacheNames = CacheNames.UNREAD_COUNTS, key = "#userId")
    @Transactional(readOnly = true)
    public long unreadCount(Long userId) {
        return notificationRepository.countByRecipientIdAndReadFalse(userId);
    }

    @Transactional
    @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, key = "#userId")
    public String open(Long notificationId, Long userId) {
        Notification notification = notificationRepository.findByIdAndRecipientId(notificationId, userId)
                .orElseThrow(() -> new BusinessException("消息不存在或已被清理"));
        if (!notification.isRead()) {
            notification.setRead(true);
            notificationRepository.save(notification);
        }
        return safeLink(notification.getLink());
    }

    @Transactional
    @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, key = "#userId")
    public void markAllRead(Long userId) {
        notificationRepository.markAllRead(userId);
    }

    @Transactional
    @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, key = "#userId")
    public int clearRead(Long userId) {
        return notificationRepository.deleteAllRead(userId);
    }

    /**
     * 为单个员工创建站内消息。
     */
    @Transactional
    public void notifyEmployee(Employee recipient, String title, String content, NotificationType type, String link) {
        if (recipient == null) {
            return;
        }
        Notification notification = new Notification();
        notification.setRecipient(recipient);
        notification.setTitle(truncate(title, 160));
        notification.setContent(truncate(content, 1000));
        notification.setType(type);
        notification.setLink(safeLink(link));
        notification.setRead(false);
        notificationRepository.save(notification);
    }

    @Transactional
    public void notifyTaskCandidates(List<Employee> recipients, String title, String content,
                                     NotificationType type, String link) {
        for (Employee recipient : recipients) {
            notifyEmployee(recipient, title, content, type, link);
        }
    }

    /**
     * 同一申请同时仅有一个激活节点，按链接关闭本轮提醒以兼容旧消息。
     * recipientId 为空时关闭本轮全部待办，否则返回仍有提醒的其他候选人，供交接去重。
     */
    @Transactional
    public Set<Long> closeTodos(ApprovalApplication application, Long recipientId, String result) {
        Set<Long> remaining = new HashSet<>();
        for (Notification notice : notificationRepository.findByLinkAndType(
                "/applications/" + application.getId(), NotificationType.TODO)) {
            if (recipientId != null && !recipientId.equals(notice.getRecipient().getId())) {
                remaining.add(notice.getRecipient().getId());
                continue;
            }
            notice.setRead(true);
            notice.setType(NotificationType.APPROVAL);
            notice.setTitle(truncate(result + " · " + notice.getTitle().replaceFirst("^待办审批：", ""), 160));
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
    @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, key = "#recipient.id")
    public void workUpdate(Employee recipient, Long taskId, String title, String content, boolean removed) {
        var link = "/tasks/" + taskId;
        if (removed) notificationRepository.closeTaskLinks(recipient.getId(), link);
        if (title != null && recipient.isEnabled()) {
            notifyEmployee(recipient, title, content, NotificationType.SYSTEM, removed ? "/tasks" : link);
        }
    }
}
