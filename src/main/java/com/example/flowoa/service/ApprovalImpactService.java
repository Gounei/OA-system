package com.example.flowoa.service;

import static com.example.flowoa.domain.TaskStatus.APPROVED;
import static com.example.flowoa.domain.TaskStatus.PENDING;
import static com.example.flowoa.domain.TaskStatus.WAITING;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalImpactRepository;
import com.example.flowoa.repository.ApprovalImpactRepository.Step;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;

/** 在外层组织变更事务内复查，页面预览不作为写入授权。 */
@Service
public class ApprovalImpactService {
    private final ApprovalImpactRepository steps;
    private final EmployeeRepository employees;
    private final DepartmentRepository departments;

    public ApprovalImpactService(ApprovalImpactRepository steps, EmployeeRepository employees,
                                 DepartmentRepository departments) {
        this.steps = steps;
        this.employees = employees;
        this.departments = departments;
    }

    public record Impact(int affected, int blocked, String message) {
        static final Impact NONE = new Impact(0, 0, "");

        public void requireCoverage() {
            if (blocked > 0) throw new BusinessException(message);
        }
    }

    public Impact remove(Employee employee) {
        Role role = employee.getRole();
        if (role == Role.EMPLOYEE || !employee.isEnabled()) return Impact.NONE;
        if (role == Role.MANAGER) {
            Map<Long, List<Employee>> byUnit = new LinkedHashMap<>();
            for (var unit : departments.findAllByOrderByIdAsc()) {
                byUnit.put(unit.getId(), managers(unit.getManager(), unit.getDelegate()));
            }
            return check(role, null, employee.getId(), id -> byUnit.getOrDefault(id, List.of()));
        }
        var pool = employees.findByRoleAndEnabledTrueOrderByIdAsc(role);
        return check(role, null, employee.getId(), id -> pool);
    }

    public Impact changeLeads(Long departmentId, Employee manager, Employee delegate) {
        var proposed = managers(manager, delegate);
        return check(Role.MANAGER, departmentId, null, id -> proposed);
    }

    private List<Employee> managers(Employee manager, Employee delegate) {
        return Stream.of(manager, delegate)
                .filter(e -> e != null && e.isEnabled() && e.getRole() == Role.MANAGER).distinct().toList();
    }

    private Impact check(Role role, Long departmentId, Long removed, Function<Long, List<Employee>> pool) {
        var chains = steps.inFlight(role, departmentId, List.of(PENDING, WAITING)).stream()
                .collect(Collectors.groupingBy(Step::getNumber, LinkedHashMap::new, Collectors.toList()));
        int affected = 0;
        int blocked = 0;
        Set<String> alternatives = new LinkedHashSet<>();
        var examples = new java.util.ArrayList<String>();
        for (var chain : chains.values()) {
            Step first = chain.getFirst();
            var excluded = new HashSet<Long>();
            excluded.add(first.getApplicantId());
            chain.stream().filter(s -> s.getStatus() == APPROVED).map(Step::getApproverId).forEach(excluded::add);
            var candidates = pool.apply(first.getDepartmentId());
            if (removed != null && (excluded.contains(removed)
                    || candidates.stream().noneMatch(e -> removed.equals(e.getId())))) continue;
            if (removed != null) excluded.add(removed);
            var eligible = new LinkedHashMap<Long, String>();
            for (var e : candidates) {
                if (!excluded.contains(e.getId())) eligible.put(e.getId(), e.getFullName());
            }
            String reason = reserve(chain, eligible.keySet());
            affected++;
            if (reason == null) {
                eligible.values().stream().limit(3).forEach(alternatives::add);
            } else {
                blocked++;
                if (examples.size() < 3) examples.add(first.getNumber() + " · " + reason);
            }
        }
        if (affected == 0) return Impact.NONE;
        if (blocked > 0) {
            String action = role == Role.MANAGER ? "调整部门负责人或代理经理" : "补充启用中的" + role.getLabel();
            return new Impact(affected, blocked, blocked + " 份在途申请将无法继续。"
                    + String.join("，", examples) + (blocked > examples.size() ? " 等" : "")
                    + "。请先" + action + "，已指定的会签或加签须先完成或撤回。");
        }
        String names = alternatives.stream().limit(3).collect(Collectors.joining("、"));
        return new Impact(affected, 0, "已检查 " + affected + " 份在途申请，审批人充足。"
                + (names.isEmpty() ? "" : "可接手人员包括" + names + "。"));
    }

    // 每份申请独立分配。已签人员必须回避，冻结的会签及加签须保留本人，
    // 同角色多个普通节点逐一占用独立名额，未激活会签需要至少两人。
    private String reserve(List<Step> chain, Set<Long> eligible) {
        int required = 0;
        for (var s : chain) {
            if (s.getStatus() == APPROVED) continue;
            boolean joint = Boolean.TRUE.equals(s.getJoint());
            if (s.getAddPosition() != null || (joint && s.getApproverId() != null)) {
                if (!eligible.remove(s.getApproverId())) return "未完成的会签或加签「" + s.getStepName() + "」";
            } else {
                required += joint ? 2 : 1;
            }
            if (eligible.size() < required) return (joint ? "后续会签" : "审批节点") + "「" + s.getStepName() + "」缺少独立审批人";
        }
        return null;
    }
}
