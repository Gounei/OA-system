package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.Locale;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.Role;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.EmployeeRepository;

/** 记录外部付款回执，不调用银行接口。每份已批报销只允许一次全额登记。 */
@Service
public class PaymentService {
    private final EmployeeRepository employees;
    private final ApprovalApplicationRepository applications;
    private final NotificationService notifications;
    private final AuditService audit;

    public PaymentService(EmployeeRepository employees, ApprovalApplicationRepository applications,
            NotificationService notifications, AuditService audit) {
        this.employees = employees;
        this.applications = applications;
        this.notifications = notifications;
        this.audit = audit;
    }

    private Employee finance(Long id) {
        return employees.findById(id).filter(e -> e.isEnabled() && e.getRole() == Role.FINANCE)
                .orElseThrow(() -> new AccessDeniedException("需要财务权限"));
    }

    @Transactional(readOnly = true)
    public Page<ApprovalApplication> list(Long user, boolean paid, String keyword, int page) {
        finance(user);
        var sort = paid ? Sort.by("paidAt").descending() : Sort.by("completedAt");
        return applications.paymentQueue(paid, "%" + keyword.strip().toLowerCase(Locale.ROOT) + "%",
                PageRequest.of(Math.max(0, page), 10, sort.and(Sort.by("id"))));
    }

    @Transactional
    @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, allEntries = true)
    public void register(Long user, Long id, String receipt) {
        var actor = finance(user);
        var app = applications.findByIdForUpdate(id)
                .filter(a -> a.getType() == ApplicationType.EXPENSE && a.getStatus() == ApplicationStatus.APPROVED)
                .orElseThrow(() -> new BusinessException("只能登记已通过的报销"));
        if (user.equals(app.getApplicant().getId())) throw new BusinessException("本人报销需由其他财务人员登记");
        String code = receipt.strip().toUpperCase(Locale.ROOT);
        if (!code.matches("[0-9A-Z_-]{4,64}")) throw new BusinessException("回执号需为 4 至 64 位字母、数字、短横线或下划线");
        if (code.equals(app.getReceiptNo())) return;
        if (app.getPaidAt() != null) throw new BusinessException("该报销已有付款回执，不能重复登记");
        if (applications.existsByReceiptNo(code)) throw new BusinessException("此回执已用于其他报销");
        app.setPaidAt(LocalDateTime.now());
        app.setPaidBy(actor.getFullName());
        app.setReceiptNo(code);
        applications.flush();
        notifications.notifyEmployee(app.getApplicant(), "报销已付款：" + app.getTitle(),
                "财务已登记付款回执，金额 ¥" + app.getAmount().toPlainString() + "。",
                NotificationType.APPROVAL, "/applications/" + id);
        audit.record(actor, "登记付款", "申请", id, "报销单 " + app.getApplicationNo() + " 已全额登记");
    }
}
