package com.example.flowoa.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.DashboardStats;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;

@Service
public class DashboardService {

    private final ApprovalApplicationRepository applicationRepository;
    private final ApprovalTaskRepository taskRepository;
    private final EmployeeRepository employeeRepository;
    private final DepartmentRepository departmentRepository;
    private final NotificationRepository notificationRepository;

    public DashboardService(ApprovalApplicationRepository applicationRepository,
                            ApprovalTaskRepository taskRepository,
                            EmployeeRepository employeeRepository,
                            DepartmentRepository departmentRepository,
                            NotificationRepository notificationRepository) {
        this.applicationRepository = applicationRepository;
        this.taskRepository = taskRepository;
        this.employeeRepository = employeeRepository;
        this.departmentRepository = departmentRepository;
        this.notificationRepository = notificationRepository;
    }

    /**
     * 工作台统计缓存 5 分钟；申请、审批、员工等变更会主动清空该缓存。
     */
    @Cacheable(cacheNames = CacheNames.DASHBOARD, key = "#userId")
    @Transactional(readOnly = true)
    public DashboardStats stats(Long userId) {
        Employee actor = employeeRepository.findById(userId)
                .orElseThrow(() -> new BusinessException("员工账号不存在"));
        LocalDate firstDay = LocalDate.now().withDayOfMonth(1);
        LocalDateTime monthStart = firstDay.atStartOfDay();
        LocalDateTime nextMonthStart = firstDay.plusMonths(1).atStartOfDay();

        DashboardStats stats = new DashboardStats();
        stats.setTotalEmployees(employeeRepository.count());
        stats.setActiveEmployees(employeeRepository.countByEnabledTrue());
        stats.setTotalDepartments(departmentRepository.count());

        long pending = applicationRepository.countByStatus(ApplicationStatus.PENDING);
        long approved = applicationRepository.countByStatus(ApplicationStatus.APPROVED);
        long rejected = applicationRepository.countByStatus(ApplicationStatus.REJECTED);
        long withdrawn = applicationRepository.countByStatus(ApplicationStatus.WITHDRAWN);
        long total = pending + approved + rejected + withdrawn;
        stats.setPendingApplications(pending);
        stats.setApprovedApplications(approved);
        stats.setRejectedApplications(rejected);
        stats.setWithdrawnApplications(withdrawn);
        stats.setTotalApplications(total);
        stats.setPendingPercent(percent(pending, total));
        stats.setApprovedPercent(percent(approved, total));
        stats.setRejectedPercent(percent(rejected, total));
        stats.setWithdrawnPercent(percent(withdrawn, total));

        stats.setMyApplications(applicationRepository.countByApplicantId(userId));
        stats.setMyPending(applicationRepository.countByApplicantIdAndStatus(userId, ApplicationStatus.PENDING));
        stats.setMyApproved(applicationRepository.countByApplicantIdAndStatus(userId, ApplicationStatus.APPROVED));
        stats.setTodoCount(taskRepository.countPendingForUser(TaskStatus.PENDING, userId, actor.getRole()));
        stats.setUnreadCount(notificationRepository.countByRecipientIdAndReadFalse(userId));

        stats.setMonthlyNew(applicationRepository
                .countByCreatedAtGreaterThanEqualAndCreatedAtLessThan(monthStart, nextMonthStart));
        stats.setMonthlyApproved(applicationRepository.countByStatusAndCompletedAtGreaterThanEqualAndCompletedAtLessThan(
                ApplicationStatus.APPROVED, monthStart, nextMonthStart));
        BigDecimal monthlyAmount = applicationRepository.sumApprovedAmount(
                ApplicationStatus.APPROVED, monthStart, nextMonthStart,
                List.of(ApplicationType.EXPENSE, ApplicationType.PROCUREMENT));
        stats.setMonthlyApprovedAmount(monthlyAmount == null ? BigDecimal.ZERO : monthlyAmount);
        return stats;
    }

    @Transactional(readOnly = true)
    public List<ApprovalApplication> recent(Long userId) {
        Employee actor = employeeRepository.findById(userId)
                .orElseThrow(() -> new BusinessException("员工账号不存在"));
        if (actor.getRole() == Role.ADMIN || actor.getRole() == Role.HR) {
            return applicationRepository.findTop5ByOrderByCreatedAtDesc();
        }
        return applicationRepository.findTop5ByApplicantIdOrderByCreatedAtDesc(userId);
    }

    private int percent(long value, long total) {
        if (total == 0) {
            return 0;
        }
        return (int) Math.round(value * 100.0 / total);
    }
}
