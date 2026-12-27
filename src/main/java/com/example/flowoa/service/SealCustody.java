package com.example.flowoa.service;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;

/** 每种印章按配置的先后次序选择在职保管人。按印章指定名单后不回退到其他印章的授权。 */
@Service
public class SealCustody {
    private final List<String> defaults;
    private final Map<String, List<String>> routes;
    private final List<String> names;
    private final EmployeeRepository employees;
    private final RequestDocuments documents;

    public SealCustody(@Value("${oa.seal-custodian:}") String configured, Environment env,
                       EmployeeRepository employees, RequestDocuments documents) {
        this.employees = employees;
        this.documents = documents;
        defaults = parse(configured);
        routes = Binder.get(env).bind("oa.seal-custodians", Bindable.mapOf(String.class, String.class))
                .orElse(Map.of()).entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> parse(e.getValue())));
        names = java.util.stream.Stream.concat(defaults.stream(), routes.values().stream().flatMap(List::stream))
                .distinct().toList();
    }

    private static List<String> parse(String value) {
        return Arrays.stream(value.split(",")).map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
    }

    boolean primary(String username) {
        // 仅在没有按印章区分授权时兼容旧版未分派的历史记录。
        return routes.isEmpty() && !defaults.isEmpty() && defaults.getFirst().equals(username);
    }

    private List<String> keepers(ApprovalApplication app) {
        if (routes.isEmpty()) return defaults;
        var details = documents.decode(app.getBusinessData());
        return details == null || details.getCategory() == null ? defaults
                : routes.getOrDefault(details.getCategory(), defaults);
    }

    boolean assigned(ApprovalApplication app, Employee actor) {
        return actor.isEnabled() && !actor.getId().equals(app.getApplicant().getId())
                && (app.getExecutionOwnerId() == null ? primary(actor.getUsername())
                                                     : actor.getId().equals(app.getExecutionOwnerId()))
                && keepers(app).contains(actor.getUsername());
    }

    // 提交和审批都先按主键锁人员，再锁申请，保证与停用串行。
    Employee lockParticipants(Long applicant) {
        if (names.isEmpty()) return employees.findByIdForUpdate(applicant)
                .orElseThrow(() -> new BusinessException("申请人账号不存在"));
        return employees.lockSealParticipants(applicant, names).stream()
                .filter(e -> e.getId().equals(applicant)).findFirst()
                .orElseThrow(() -> new BusinessException("申请人账号不存在"));
    }

    Map<String, Employee> active() {
        Collection<Employee> staff = names.isEmpty() ? List.of() : employees.findByUsernameInAndEnabledTrue(names);
        return staff.stream().collect(Collectors.toMap(Employee::getUsername, Function.identity()));
    }

    Employee choose(ApprovalApplication app, Map<String, Employee> active, Long excluded) {
        Employee fallback = null;
        for (var name : keepers(app)) {
            var e = active.get(name);
            if (e == null || e.getId().equals(excluded) || e.getId().equals(app.getApplicant().getId())) continue;
            if (e.getId().equals(app.getExecutionOwnerId())) return e;
            if (fallback == null) fallback = e;
        }
        return fallback;
    }

    void assign(ApprovalApplication app) {
        var keeper = choose(app, active(), null);
        if (keeper == null) throw new BusinessException("该印章暂无可登记的在职保管人，请联系管理员安排其他保管人");
        app.setExecutionOwnerId(keeper.getId());
    }
}
