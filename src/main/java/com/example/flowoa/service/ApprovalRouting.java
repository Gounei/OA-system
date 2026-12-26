package com.example.flowoa.service;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;

import com.example.flowoa.domain.ApprovalFlowStep;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;

/** 在调用方的提交、审批或人员变更事务中校验并分配审批人。 */
@Service
public class ApprovalRouting {
    private final EmployeeRepository employees;
    private final DepartmentRepository departments;
    private final ApprovalTaskRepository tasks;
    private final NotificationService notifications;

    public ApprovalRouting(EmployeeRepository employees, DepartmentRepository departments,
                           ApprovalTaskRepository tasks, NotificationService notifications) {
        this.employees = employees;
        this.departments = departments;
        this.tasks = tasks;
        this.notifications = notifications;
    }

    public void validate(List<ApprovalFlowStep> steps, Employee applicant) {
        var counts = new EnumMap<Role, Integer>(Role.class);
        for (var step : steps) {
            Role role = step.getApproverRole();
            int required = counts.merge(role, 1, Integer::sum);
            if (eligible(role, applicant.getDepartment().getId(), Set.of(applicant.getId())).size() < required) {
                throw unavailable(step.getStepName(), role);
            }
        }
    }

    private List<Employee> eligible(Role role, Long departmentId, Set<Long> excluded) {
        if (role == Role.MANAGER) {
            return departments.findById(departmentId).stream()
                    .flatMap(d -> Stream.of(d.getManager(), d.getDelegate()))
                    .filter(e -> e != null && e.isEnabled() && e.getRole() == Role.MANAGER)
                    .filter(e -> !excluded.contains(e.getId())).distinct().toList();
        }
        return employees.findByRoleAndEnabledTrueOrderByIdAsc(role).stream()
                .filter(e -> !excluded.contains(e.getId())).toList();
    }

    private BusinessException unavailable(String step, Role role) {
        String action = role == Role.MANAGER ? "配置所属部门的负责人或代理经理" : "补充启用中的" + role.getLabel();
        return new BusinessException("节点「" + step + "」暂无可用的独立审批人，请联系管理员" + action + "后重试");
    }

    public List<Employee> assign(ApprovalTask task) {
        var app = task.getApplication();
        var excluded = new HashSet<>(tasks.previousApprovers(app.getId()));
        excluded.add(app.getApplicant().getId());
        Role role = task.getApproverRole();
        var candidates = eligible(role, app.getApplicantDepartmentId(), excluded);
        if (candidates.isEmpty()) throw unavailable(task.getStepName(), role);
        if (role == Role.MANAGER) {
            task.setApprover(candidates.get(0));
            return List.of(task.getApprover());
        }
        return candidates;
    }

    public boolean mayAct(ApprovalTask task, Employee actor) {
        if (!actor.isEnabled() || actor.getRole() != task.getApproverRole()
                || actor.getId().equals(task.getApplication().getApplicant().getId())) return false;
        if (task.getApprover() == null ? actor.getRole() == Role.MANAGER
                : !task.getApprover().getId().equals(actor.getId())) return false;
        return !tasks.previousApprovers(task.getApplication().getId()).contains(actor.getId());
    }

    /** 无法交接时回滚人员调整，防止最后一位候选人离开后无人可审。 */
    public void onAccessRemoved(Employee employee, Role previousRole) {
        if (previousRole == Role.EMPLOYEE) return;
        for (ApprovalTask task : tasks.findByStatusAndApproverRoleOrderById(TaskStatus.PENDING, previousRole)) {
            if (task.getApprover() != null && !employee.getId().equals(task.getApprover().getId())) continue;
            var app = task.getApplication();
            var notified = notifications.closeTodos(app, employee.getId(), "已转交");
            var recipients = assign(task).stream().filter(e -> !notified.contains(e.getId())).toList();
            if (!recipients.isEmpty()) notifyTransfer(task, recipients);
        }
    }

    /** 新入职、重新启用或调入角色池时，补发本人已有处理权限的待办。 */
    public void onAccessGranted(Employee employee) {
        Role role = employee.getRole();
        if (!employee.isEnabled() || role == Role.EMPLOYEE || role == Role.MANAGER) return;
        for (ApprovalTask task : tasks.pendingWithoutNotice(employee.getId(), role, TaskStatus.PENDING)) {
            notifyTransfer(task, List.of(employee));
        }
    }

    public void checkDepartmentRemoval(Long departmentId) {
        if (tasks.existsByApplicationApplicantDepartmentIdAndApproverRoleAndStatusIn(departmentId, Role.MANAGER,
                List.of(TaskStatus.WAITING, TaskStatus.PENDING))) {
            throw new BusinessException("该部门仍有待处理的经理审批节点，暂不能删除");
        }
    }

    public void onDepartmentChange(Long departmentId) {
        for (ApprovalTask task : tasks.findByStatusAndApproverRoleOrderById(TaskStatus.PENDING, Role.MANAGER)) {
            var app = task.getApplication();
            if (!departmentId.equals(app.getApplicantDepartmentId())) continue;
            Long oldId = task.getApprover() == null ? null : task.getApprover().getId();
            var recipients = assign(task);
            if (!task.getApprover().getId().equals(oldId)) {
                notifications.closeTodos(app, null, "已转交");
                notifyTransfer(task, recipients);
            }
        }
    }

    private void notifyTransfer(ApprovalTask task, List<Employee> recipients) {
        var app = task.getApplication();
        notifications.notifyTaskCandidates(recipients, "待办审批：" + app.getApplicantName() + "的" + app.getType().getLabel(),
                "「" + app.getTitle() + "」已转交给您，请处理「" + task.getStepName() + "」。",
                NotificationType.TODO, "/applications/" + app.getId());
    }
}
