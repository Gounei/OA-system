package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApprovalDelegation;
import com.example.flowoa.domain.Department;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.DelegationRepository;
import com.example.flowoa.repository.EmployeeRepository;

@Service
public class DelegationService {
    private final DelegationRepository rules;
    private final EmployeeRepository employees;
    private final AuditService audit;

    public DelegationService(DelegationRepository rules, EmployeeRepository employees, AuditService audit) {
        this.rules = rules;
        this.employees = employees;
        this.audit = audit;
    }

    private Employee operator(Long actorId) {
        return employees.findById(actorId).filter(Employee::isEnabled)
                .filter(e -> e.getRole() == Role.ADMIN || e.getRole() == Role.HR)
                .orElseThrow(() -> new AccessDeniedException("无权管理审批代理"));
    }

    public record Choice(String key, String label) {}
    public record Desk(List<Choice> choices, Page<ApprovalDelegation> history, LocalDateTime now) {}

    private String key(Department d) {
        return d.getId() + "/" + d.getManager().getId() + "/" + d.getDelegate().getId();
    }

    @Transactional(readOnly = true)
    public Desk desk(Long actorId, int page) {
        var history = history(actorId, page);
        var choices = rules.choices().stream().map(d -> new Choice(key(d),
                d.getName() + " · " + d.getManager().getFullName() + " → " + d.getDelegate().getFullName())).toList();
        return new Desk(choices, history.items(), history.now());
    }

    public record History(Page<ApprovalDelegation> items, LocalDateTime now) {}

    @Transactional(readOnly = true)
    public History history(Long actorId, int page) {
        operator(actorId);
        var now = LocalDateTime.now();
        return new History(rules.history(now, PageRequest.of(Math.max(page, 0), 10)), now);
    }

    private boolean valid(Employee employee) {
        return employee != null && employee.isEnabled() && employee.getRole() == Role.MANAGER;
    }

    private boolean configured(Department d) {
        return valid(d.getManager()) && valid(d.getDelegate()) && !d.getManager().getId().equals(d.getDelegate().getId());
    }

    /** 优先级仅对当前部门和保存时的原组合有效，最终仍需经过原审批链的全部回避规则。 */
    boolean prefersDelegate(Department d, LocalDateTime now) {
        return configured(d) && rules.active(d.getId(), d.getManager().getId(), d.getDelegate().getId(), now);
    }

    @Transactional
    public Long create(Long actorId, String pair, LocalDateTime start, LocalDateTime end, String reason) {
        Employee actor = operator(actorId);
        if (pair == null || !pair.matches("[0-9]{1,18}/[0-9]{1,18}/[0-9]{1,18}")) {
            throw new BusinessException("请选择部门和代理经理");
        }
        String note = reason == null ? "" : reason.strip();
        if (note.length() > 200) throw new BusinessException("代理事由不能超过 200 个字");
        var department = rules.lockDepartment(Long.parseLong(pair.split("/")[0]))
                .orElseThrow(() -> new BusinessException("部门已不存在，请重新选择"));
        var manager = department.getManager();
        var delegate = department.getDelegate();
        if (!configured(department) || !key(department).equals(pair)
                || rules.lockManagers(List.of(manager.getId(), delegate.getId())).size() != 2) {
            throw new BusinessException("部门负责人或代理经理已变更或不可用，请重新选择");
        }
        var now = LocalDateTime.now();
        if (start == null || end == null || start.getYear() < 1000 || end.getYear() > 9999 || !end.isAfter(start))
            throw new BusinessException("请输入有效的起止时间，结束时间须晚于开始时间");
        if (!end.isAfter(now)) throw new BusinessException("结束时间须晚于当前时间");
        // 已到开始时刻则立即生效。相邻区间共用一个端点，不产生重复代理。
        if (start.isBefore(now)) start = now;
        for (var existing : rules.openForDepartment(department.getId(), now)) {
            if (existing.getStartsAt().isBefore(end) && existing.getEndsAt().isAfter(start))
                throw new BusinessException("该部门在所选时间内已有代理安排，请调整起止时间");
        }
        var rule = rules.save(new ApprovalDelegation(department, start, end, note, actor, now));
        audit.record(actor, "设置审批代理", "审批代理", rule.getId(), detail(rule));
        return rule.getId();
    }

    @Transactional
    public void revoke(Long actorId, Long id) {
        Employee actor = operator(actorId);
        var rule = rules.lockRule(id).orElseThrow(() -> new BusinessException("代理记录不存在"));
        var now = LocalDateTime.now();
        if (!rule.open(now)) throw new BusinessException("该代理安排已结束或失效，请刷新后查看");
        rule.revoke(now, actor);
        audit.record(actor, "撤销审批代理", "审批代理", rule.getId(), detail(rule));
    }

    private String detail(ApprovalDelegation rule) {
        return rule.getDepartmentName() + " · " + rule.getManagerName() + " → " + rule.getDelegateName()
                + " · " + rule.getStartsAt().withNano(0) + " 至 " + rule.getEndsAt().withNano(0);
    }

    // 在人员、部门变更的原事务内将旧规则永久失效，换回原组合也不能恢复旧授权。
    void accessRemoved(Long employeeId) {
        var now = LocalDateTime.now();
        employees.findByIdForUpdate(employeeId);
        rules.openForEmployee(employeeId, now).forEach(r -> r.revoke(now, null));
    }

    void departmentChanged(Long id, boolean removing) {
        var locked = rules.lockDepartment(id).orElseThrow(() -> new BusinessException("部门已不存在"));
        Department current = removing ? null : locked;
        var now = LocalDateTime.now();
        for (var rule : rules.openForDepartment(id, now)) {
            if (current == null || !configured(current) || !rule.getManagerId().equals(current.getManager().getId())
                    || !rule.getDelegateId().equals(current.getDelegate().getId())) {
                rule.revoke(now, null);
            }
        }
    }
}
