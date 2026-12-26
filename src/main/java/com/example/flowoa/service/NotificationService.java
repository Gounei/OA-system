package com.example.flowoa.service;

import java.util.List;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Notification;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;

@Service
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final EmployeeRepository employeeRepository;

    public NotificationService(NotificationRepository notificationRepository, EmployeeRepository employeeRepository) {
        this.notificationRepository = notificationRepository;
        this.employeeRepository = employeeRepository;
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
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.DASHBOARD, allEntries = true)
    })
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
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.DASHBOARD, allEntries = true)
    })
    public void markAllRead(Long userId) {
        notificationRepository.markAllRead(userId);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.DASHBOARD, allEntries = true)
    })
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

    /**
     * 通知某个审批任务的所有候选人：指定审批人只通知本人，角色池通知该角色下全部启用员工。
     */
    @Transactional
    public void notifyTaskCandidates(ApprovalTask task, String title, String content,
                                     NotificationType type, String link) {
        Long applicantId = task.getApplication().getApplicant().getId();
        if (task.getApprover() != null) {
            if (!task.getApprover().getId().equals(applicantId)) {
                notifyEmployee(task.getApprover(), title, content, type, link);
            }
            return;
        }
        List<Employee> candidates = employeeRepository.findByRoleAndEnabledTrueOrderByIdAsc(task.getApproverRole());
        for (Employee candidate : candidates) {
            if (!candidate.getId().equals(applicantId)) {
                notifyEmployee(candidate, title, content, type, link);
            }
        }
    }

    /** 同一申请同时仅有一个激活节点。关闭本轮提醒后再通知下一节点，兼容旧消息。 */
    @Transactional
    public void closeTodos(ApprovalApplication application, Long recipientId, String result) {
        for (Notification notice : notificationRepository.findByLinkAndType(
                "/applications/" + application.getId(), NotificationType.TODO)) {
            if (recipientId != null && !recipientId.equals(notice.getRecipient().getId())) continue;
            notice.setRead(true);
            notice.setType(NotificationType.APPROVAL);
            notice.setTitle(truncate(result + " · " + notice.getTitle().replaceFirst("^待办审批：", ""), 160));
            notice.setContent("「" + application.getTitle() + "」" + result + "，无需再处理。");
            notice.setLink(null);
        }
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
}
