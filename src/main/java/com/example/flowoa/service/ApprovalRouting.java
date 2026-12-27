package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;

import com.example.flowoa.domain.ApprovalFlowStep;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;

/** 在调用方的提交、审批或人员变更事务中校验并分配审批人。 */
@Service
public class ApprovalRouting {
    private final CounterEvictions counters;
    private final EmployeeRepository employees;
    private final DepartmentRepository departments;
    private final ApprovalTaskRepository tasks;
    private final NotificationService notifications;
    private final DelegationService delegations;

    public ApprovalRouting(EmployeeRepository employees, DepartmentRepository departments,
                           ApprovalTaskRepository tasks, NotificationService notifications,
                           DelegationService delegations, CounterEvictions counters) {
        this.counters = counters;
        this.delegations = delegations;
        this.employees = employees;
        this.departments = departments;
        this.tasks = tasks;
        this.notifications = notifications;
    }

    /** 发布时拒绝从人数上就无法执行的路径，提交时按申请人所在部门再校验。 */
    public void checkCapacity(List<ApprovalFlowStep> steps) {
        var counts = new EnumMap<Role, Integer>(Role.class);
        for (var step : steps) {
            Role role = step.getApproverRole();
            int required = counts.merge(role, step.isJoint() ? 2 : 1, Integer::sum);
            if (employees.countByRoleAndEnabledTrue(role) < required || (role == Role.MANAGER && required > 2)) {
                throw unavailable(step.getStepName(), role);
            }
        }
    }

    public List<String> validate(List<ApprovalFlowStep> steps, Employee applicant) {
        var counts = new EnumMap<Role, Integer>(Role.class);
        List<String> preview = new ArrayList<>();
        var now = LocalDateTime.now();
        for (var step : steps) {
            Role role = step.getApproverRole();
            int prior = counts.getOrDefault(role, 0);
            var candidates = eligible(role, applicant.getDepartment().getId(), Set.of(applicant.getId()), now);
            int available = candidates.size() - prior;
            if (available < 1) throw unavailable(step.getStepName(), role);
            if (step.isJoint() && available < 2) throw tooFew(step.getStepName());
            String rule = step.isJoint() ? "全员会签 " + available + " 人"
                    : role == Role.MANAGER ? candidates.get(prior).getFullName() : "任一人审批";
            preview.add(step.getStepName() + " · " + role.getLabel() + " · " + rule);
            counts.put(role, step.isJoint() ? candidates.size() : prior + 1);
        }
        return preview;
    }

    private BusinessException tooFew(String name) {
        return new BusinessException("节点「" + name + "」会签至少需要两名独立审批人");
    }

    private List<Employee> eligible(Role role, Long departmentId, Set<Long> excluded, LocalDateTime now) {
        if (role == Role.MANAGER) {
            return departments.findById(departmentId).stream()
                    .flatMap(d -> delegations.prefersDelegate(d, now)
                            ? Stream.of(d.getDelegate(), d.getManager()) : Stream.of(d.getManager(), d.getDelegate()))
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

    private enum Assignment { KEEP_ELIGIBLE, LEAD_CHANGE }

    public List<Employee> assign(ApprovalTask task) {
        return assign(task, LocalDateTime.now(), Assignment.KEEP_ELIGIBLE);
    }

    private List<Employee> assign(ApprovalTask task, LocalDateTime now, Assignment mode) {
        var app = task.getApplication();
        var excluded = new HashSet<>(tasks.previousApprovers(app.getId()));
        excluded.add(app.getApplicant().getId());
        Role role = task.getApproverRole();
        var candidates = eligible(role, app.getApplicantDepartmentId(), excluded, now);
        if (candidates.isEmpty()) throw unavailable(task.getStepName(), role);
        if (task.isNamed()) {
            return List.of(candidates.stream().filter(e -> e.getId().equals(task.getApprover().getId())).findFirst()
                    .orElseThrow(() -> unavailable(task.getStepName(), role)));
        }
        if (task.isJoint()) {
            if (candidates.size() < 2) throw tooFew(task.getStepName());
            return candidates;
        }
        if (role == Role.MANAGER) {
            // 催办、前加签后恢复节点等路径都会再次调用 assign，不能因代理起止而换掉已指派人员。
            var assigned = task.getApprover();
            if (mode == Assignment.KEEP_ELIGIBLE && assigned != null
                    && candidates.stream().anyMatch(e -> e.getId().equals(assigned.getId()))) {
                return List.of(assigned);
            }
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
        if (previousRole == Role.MANAGER) delegations.accessRemoved(employee.getId());
        var live = List.of(TaskStatus.PENDING, TaskStatus.WAITING);
        if (tasks.existsByApproverIdAndStatusInAndAddPositionIsNotNull(employee.getId(), live)
                || tasks.existsByApproverIdAndStatusInAndJointReviewTrue(employee.getId(), live)) {
            throw new BusinessException("该人员仍有未完成的会签或加签，完成或撤回对应申请后方可调整");
        }
        for (var waiting : tasks.waitingJointReviews(previousRole, employee.getId())) {
            if (previousRole == Role.MANAGER) {
                var dept = departments.findById(waiting.getApplication().getApplicantDepartmentId());
                if (dept.isEmpty() || Stream.of(dept.get().getManager(), dept.get().getDelegate())
                        .noneMatch(e -> e != null && e.getId().equals(employee.getId()))) continue;
            }
            checkWaitingJoint(waiting);
        }
        for (ApprovalTask task : tasks.findByStatusAndApproverRoleOrderById(TaskStatus.PENDING, previousRole)) {
            if (task.getApprover() != null && !employee.getId().equals(task.getApprover().getId())) continue;
            var app = task.getApplication();
            var notified = notifications.closeTodos(app, task.getId(), employee.getId(), "已转交");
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
        delegations.departmentChanged(departmentId, true);
    }

    public void onDepartmentChange(Long departmentId) {
        delegations.departmentChanged(departmentId, false);
        // 负责人和代理互换时，原负责人仍是候选人，但普通节点应按新顺序交接。
        // 具名加签与已激活的会签仍走 assign 的原名单校验。
        var now = LocalDateTime.now();
        for (ApprovalTask waiting : tasks.findByStatusAndApproverRoleOrderById(TaskStatus.WAITING, Role.MANAGER)) {
            if (!departmentId.equals(waiting.getApplication().getApplicantDepartmentId())) continue;
            if (waiting.isNamed() || waiting.getApprover() != null) {
                // 前加签会暂停原节点，已指派的普通经理任务也要交接，恢复节点时再发通知。
                assign(waiting, now, Assignment.LEAD_CHANGE);
            } else if (waiting.isJoint()) checkWaitingJoint(waiting);
        }
        for (ApprovalTask task : tasks.findByStatusAndApproverRoleOrderById(TaskStatus.PENDING, Role.MANAGER)) {
            var app = task.getApplication();
            if (!departmentId.equals(app.getApplicantDepartmentId())) continue;
            Long oldId = task.getApprover() == null ? null : task.getApprover().getId();
            var recipients = assign(task, now, Assignment.LEAD_CHANGE);
            if (!task.getApprover().getId().equals(oldId)) {
                notifications.closeTodos(app, task.getId(), null, "已转交");
                notifyTransfer(task, recipients);
            }
        }
    }

    private void notifyTransfer(ApprovalTask task, List<Employee> recipients) {
        var app = task.getApplication();
        notifications.notifyTaskCandidates(task, recipients, "待办审批：" + app.getApplicantName() + "的" + app.getType().getLabel(),
                "「" + app.getTitle() + "」已转交给您，请处理「" + task.getStepName() + "」。");
    }

    /** 首次激活会签时冻结名单，每人生成一个可独立锁定、留痕和查询的任务。 */
    public List<Employee> activate(List<ApprovalTask> stage, LocalDateTime now) {
        var recipients = new ArrayList<Employee>();
        for (var task : stage) {
            if (task.getStatus() != TaskStatus.WAITING) continue;
            var candidates = assign(task, now, Assignment.KEEP_ELIGIBLE);
            if (task.isJoint() && task.getApprover() == null) {
                task.setApprover(candidates.getFirst());
                for (Employee signer : candidates.subList(1, candidates.size())) {
                    ApprovalTask vote = new ApprovalTask();
                    vote.setApplication(task.getApplication());
                    vote.setStepName(task.getStepName());
                    vote.setStepOrder(task.getStepOrder());
                    vote.setApproverRole(task.getApproverRole());
                    vote.setJoint(true);
                    vote.setApprover(signer);
                    vote.setStatus(TaskStatus.PENDING);
                    vote.setActivatedAt(now);
                    tasks.save(vote);
                }
            }
            recipients.addAll(candidates);
            task.setStatus(TaskStatus.PENDING);
            if (task.getActivatedAt() == null) task.setActivatedAt(now);
        }
        if (recipients.isEmpty()) throw new BusinessException("下一审批节点缺少可激活的任务");
        recipients.forEach(employee -> counters.pending(employee.getId()));
        return recipients;
    }

    /** 在覆盖审批人或状态前收集原候选人。员工可清理已读提醒，不能以通知表代替审批权限。 */
    void pendingRemoved(ApprovalTask task) {
        if (task.getStatus() != TaskStatus.PENDING) return;
        if (task.getApprover() != null) {
            counters.pending(task.getApprover().getId());
        } else if (task.getApproverRole() != Role.MANAGER) {
            var app = task.getApplication();
            tasks.poolMemberIds(app.getId(), task.getApproverRole(), app.getApplicant().getId())
                    .forEach(counters::pending);
        }
    }

    /** 加签不得挤占当前候选人或后续节点必需的独立名额。 */
    public List<Employee> additionalCandidates(ApprovalTask current, List<ApprovalTask> chain) {
        var app = current.getApplication();
        var blocked = new HashSet<Long>();
        blocked.add(app.getApplicant().getId());
        var required = new EnumMap<Role, Integer>(Role.class);
        for (var t : chain) {
            if (t.getApprover() != null) blocked.add(t.getApprover().getId());
            else if (t.getStatus() == TaskStatus.WAITING) {
                required.merge(t.getApproverRole(), t.isJoint() ? 2 : 1, Integer::sum);
            }
        }
        List<Employee> result = new ArrayList<>();
        for (var role : Role.values()) {
            if (role == Role.EMPLOYEE || (current.getApprover() == null && current.getApproverRole() == role)) continue;
            var available = eligible(role, app.getApplicantDepartmentId(), blocked, LocalDateTime.now());
            if (available.size() > required.getOrDefault(role, 0)) result.addAll(available);
        }
        return result;
    }

    /** 会签激活前只有占位节点。为之前的同角色单人审批预留名额，不提前冻结签名人。 */
    private void checkWaitingJoint(ApprovalTask joint) {
        var app = joint.getApplication();
        var role = joint.getApproverRole();
        var excluded = new HashSet<Long>();
        excluded.add(app.getApplicant().getId());
        int required = 2;
        for (var step : tasks.findByApplicationIdOrderByStepOrderAsc(app.getId())) {
            if (step.getApprover() != null && (step.getStatus() == TaskStatus.APPROVED || step.isNamed())) {
                excluded.add(step.getApprover().getId());
            } else if (step.getStepOrder() < joint.getStepOrder() && step.getApproverRole() == role
                    && (step.getStatus() == TaskStatus.WAITING || step.getStatus() == TaskStatus.PENDING)) {
                required++;
            }
        }
        if (eligible(role, app.getApplicantDepartmentId(), excluded, LocalDateTime.now()).size() < required) {
            throw new BusinessException("该调整会使后续会签「" + joint.getStepName()
                    + "」缺少独立审批人，请先补充人员或处理对应申请");
        }
    }
}
