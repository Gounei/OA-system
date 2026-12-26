package com.example.flowoa.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.EnumMap;
import java.util.List;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.DashboardStats;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;

@Service
public class DashboardService {

    private final ApprovalApplicationRepository applicationRepository;
    private final EmployeeRepository employeeRepository;
    private final DepartmentRepository departmentRepository;

    public DashboardService(ApprovalApplicationRepository applicationRepository,
                            EmployeeRepository employeeRepository,
                            DepartmentRepository departmentRepository) {
        this.applicationRepository = applicationRepository;
        this.employeeRepository = employeeRepository;
        this.departmentRepository = departmentRepository;
    }

    // 汇总缓存和个人缓存分开，员工详情、待办及未读从各自的权限范围查询。
    @Cacheable(cacheNames = CacheNames.DASHBOARD, key = "(#user.role.companyStats ? 'company' : 'mine:' + #user.id) + ':' + #month")
    @Transactional(readOnly = true)
    public DashboardStats stats(OaUserDetails user, YearMonth month) {
        boolean company = user.getRole().isCompanyStats();
        Long owner = company ? null : user.getId();
        LocalDateTime monthStart = month.atDay(1).atStartOfDay();
        LocalDateTime nextMonthStart = monthStart.plusMonths(1);

        DashboardStats stats = new DashboardStats();
        if (company) {
            stats.setTotalEmployees(employeeRepository.count());
            stats.setActiveEmployees(employeeRepository.countByEnabledTrue());
            stats.setTotalDepartments(departmentRepository.count());
        }
        var counts = new EnumMap<ApplicationStatus, Long>(ApplicationStatus.class);
        applicationRepository.countsByStatus(owner).forEach(row -> counts.put(row.getStatus(), row.getTotal()));
        long pending = counts.getOrDefault(ApplicationStatus.PENDING, 0L);
        long approved = counts.getOrDefault(ApplicationStatus.APPROVED, 0L);
        long rejected = counts.getOrDefault(ApplicationStatus.REJECTED, 0L);
        long withdrawn = counts.getOrDefault(ApplicationStatus.WITHDRAWN, 0L);
        long returned = counts.getOrDefault(ApplicationStatus.RETURNED, 0L);
        long total = pending + approved + rejected + withdrawn + returned;
        stats.setReturnedApplications(returned);
        stats.setReturnedPercent(percent(returned, total));
        stats.setPendingApplications(pending);
        stats.setApprovedApplications(approved);
        stats.setRejectedApplications(rejected);
        stats.setWithdrawnApplications(withdrawn);
        stats.setTotalApplications(total);
        stats.setPendingPercent(percent(pending, total));
        stats.setApprovedPercent(percent(approved, total));
        stats.setRejectedPercent(percent(rejected, total));
        stats.setWithdrawnPercent(percent(withdrawn, total));

        stats.setMonthlyNew(applicationRepository.countNew(owner, monthStart, nextMonthStart));
        stats.setMonthlyApproved(applicationRepository.countApproved(owner, monthStart, nextMonthStart));
        BigDecimal monthlyAmount = applicationRepository.sumApprovedAmount(
                owner, ApplicationStatus.APPROVED, monthStart, nextMonthStart,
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

    public List<ApprovalApplication> corrections(Long owner) {
        return applicationRepository.corrections(owner, PageRequest.of(0, 3));
    }
}
