package com.example.flowoa.service;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationCopy;
import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApplicationCopyRepository;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;

@Service
public class CopyService {
    private final ApplicationCopyRepository copies;
    private final ApprovalApplicationRepository applications;
    private final EmployeeRepository employees;
    private final ApprovalTaskRepository tasks;
    private final ApprovalRouting routing;
    private final NotificationService notifications;
    private final NotificationRepository notices;
    private final AuditService audit;

    public CopyService(ApplicationCopyRepository copies, ApprovalApplicationRepository applications,
            EmployeeRepository employees, ApprovalTaskRepository tasks, ApprovalRouting routing,
            NotificationService notifications, NotificationRepository notices, AuditService audit) {
        this.copies = copies;
        this.applications = applications;
        this.employees = employees;
        this.tasks = tasks;
        this.routing = routing;
        this.notifications = notifications;
        this.notices = notices;
        this.audit = audit;
    }

    private List<Long> normalized(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        var values = ids.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (values.size() > 20) throw new BusinessException("每次最多抄送 20 人");
        return values;
    }

    void normalize(ApplicationForm form) {
        form.setCcIds(normalized(form.getCcIds()));
    }

    String signature(ApplicationForm form) {
        return form.getCcIds().isEmpty() ? null : form.getCcIds().stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, allEntries = true)
    public void share(Long appId, Long senderId, List<Long> ids) {
        var app = applications.findByIdForUpdate(appId).orElseThrow(() -> new BusinessException("申请不存在"));
        var sender = employees.findById(senderId).filter(Employee::isEnabled).orElseThrow();
        boolean owner = app.getApplicant().getId().equals(senderId);
        boolean current = app.getStatus() == ApplicationStatus.PENDING
                && tasks.findByApplicationIdAndStepOrderOrderById(appId, app.getCurrentStep()).stream()
                .anyMatch(t -> t.getStatus() == TaskStatus.PENDING && routing.mayAct(t, sender));
        if (!owner && !current) throw new BusinessException("仅申请人或当前审批人可以抄送");
        if (send(app, sender, normalized(ids)) == 0) throw new BusinessException("请选择尚未收到抄送的员工");
    }

    int send(ApprovalApplication app, Employee sender, List<Long> ids) {
        if (ids.isEmpty()) return 0;
        var existing = recipients(app.getId()).stream().map(ApplicationCopy::getRecipientId).collect(Collectors.toSet());
        int sent = 0;
        for (Long id : ids) {
            if (id.equals(app.getApplicant().getId()) || id.equals(sender.getId())) {
                throw new BusinessException("不能抄送本人或申请人");
            }
            if (existing.contains(id)) continue;
            var recipient = employees.findById(id).filter(Employee::isEnabled)
                    .orElseThrow(() -> new BusinessException("抄送人不存在或已停用，请重新选择"));
            var copy = copies.save(new ApplicationCopy(app, sender, recipient));
            notifications.notifyEmployee(recipient, "抄送：" + app.getTitle(),
                    sender.getFullName() + " 抄送了「" + app.getTitle() + "」，请查阅摘要。",
                    NotificationType.SYSTEM, "/copies/" + copy.getId());
            audit.record(sender, "抄送申请", "申请", app.getId(), "抄送给 " + recipient.getFullName() + "（" + id + "）");
            sent++;
        }
        return sent;
    }

    public List<ApplicationCopy> recipients(Long id) {
        return copies.findByApplicationIdOrderById(id);
    }

    public List<ApplicationCopy> sentBy(Long id, Long sender) {
        return copies.findByApplicationIdAndSenderIdOrderById(id, sender);
    }

    @Transactional(readOnly = true)
    public Page<ApplicationCopy> inbox(Long user, boolean unread, String keyword, int page) {
        return copies.inbox(user, unread, "%" + keyword.strip().toLowerCase(Locale.ROOT) + "%",
                PageRequest.of(Math.max(0, page), 10));
    }

    @Transactional
    @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, key = "#user")
    public ApplicationCopy read(Long id, Long user) {
        var copy = copies.findByIdAndRecipientId(id, user).orElseThrow(() -> new BusinessException("没有该抄送的查看权限"));
        if (copy.getReadAt() == null) {
            copy.acknowledge();
            notices.findByLinkAndType("/copies/" + id, NotificationType.SYSTEM).stream()
                    .filter(n -> n.getRecipient().getId().equals(user)).forEach(n -> n.setRead(true));
            audit.record(employees.getReferenceById(user), "已阅抄送", "申请", copy.getApplication().getId(), "已查阅抄送摘要");
        }
        return copy;
    }
}
