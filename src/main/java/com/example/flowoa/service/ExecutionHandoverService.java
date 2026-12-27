package com.example.flowoa.service;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.EmployeeRepository;

/** 停用时连同在审单据转交，避免终审产生无人接手的新待办。 */
@Service
public class ExecutionHandoverService {
    private static final Logger log = LoggerFactory.getLogger(ExecutionHandoverService.class);
    private final ApprovalApplicationRepository applications;
    private final EmployeeRepository employees;
    private final RequestRules rules;
    private final SealCustody seals;
    private final NotificationService notices;
    private final AuditService audit;

    public ExecutionHandoverService(ApprovalApplicationRepository applications, EmployeeRepository employees,
            RequestRules rules, SealCustody seals, NotificationService notices, AuditService audit) {
        this.applications = applications;
        this.employees = employees;
        this.rules = rules;
        this.seals = seals;
        this.notices = notices;
        this.audit = audit;
    }

    public record Preview(long receipts, long seals, long blockedSeals) {}

    public Preview preview(Long person) {
        var target = employees.findById(person).orElseThrow();
        var affected = applications.handoverPreview(person, seals.primary(target.getUsername()));
        return evaluate(affected, target, null, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void onDisable(Employee person, Employee actor, Employee successor) {
        var affected = applications.lockForHandover(person.getId(), seals.primary(person.getUsername()));
        evaluate(affected, person, actor, successor);
    }

    private Preview evaluate(List<ApprovalApplication> affected, Employee target, Employee actor, Employee successor) {
        long receipts = 0, stamps = 0, blocked = 0;
        Map<String, Employee> keepers = null;
        for (var app : affected) {
            if (!rules.needsExecution(app)) continue;
            boolean seal = app.getType() == ApplicationType.SEAL;
            Employee next;
            if (seal) {
                stamps++;
                if (keepers == null) keepers = seals.active();
                next = seals.choose(app, keepers, target.getId());
                if (next == null) blocked++;
            } else {
                receipts++;
                next = successor;
            }
            if (actor == null) continue;
            if (seal && next == null) throw new BusinessException("尚有用印单无人接手，请先配置其他在职保管人");
            if (!seal && (next == null || !next.isEnabled() || next.getId().equals(target.getId())
                    || next.getId().equals(actor.getId()))) {
                throw new BusinessException("还有采购单需要收货，请选择其他在职同事接手");
            }
            app.setExecutionOwnerId(next.getId());
            String action = seal ? "转交用印" : "转交收货";
            audit.record(actor, action, "申请", app.getId(), app.getApplicationNo() + " · "
                    + target.getEmployeeNo() + " → " + next.getEmployeeNo());
            if (app.getStatus() == ApplicationStatus.APPROVED) notifyHandler(app, next);
        }
        return new Preview(receipts, stamps, blocked);
    }

    void notifyHandler(ApprovalApplication app, Employee handler) {
        String action = app.getType() == ApplicationType.SEAL ? "用印登记" : "采购收货";
        notices.notifyEmployee(handler, "待" + action + "：" + app.getTitle(),
                "请核对「" + app.getTitle() + "」的已办记录和剩余数量，完成" + action + "。",
                NotificationType.SYSTEM, "/applications/" + app.getId());
    }

    // 兼容升级前的用印单和运维调整后的授权。保留仍然有效的交接，不因原保管人复职而抢回任务。
    @Transactional(propagation = Propagation.MANDATORY)
    public long reconcileSeals(long after) {
        var batch = applications.activeSeals(after, PageRequest.of(0, 100));
        if (batch.isEmpty()) return 0;
        var keepers = seals.active();
        for (var app : batch) {
            if (!rules.needsExecution(app)) continue;
            var next = seals.choose(app, keepers, null);
            if (next == null) log.warn("用印单 {} 没有可用的保管人，请检查授权名单", app.getApplicationNo());
            Long id = next == null ? null : next.getId();
            if (!Objects.equals(id, app.getExecutionOwnerId())) app.setExecutionOwnerId(id);
        }
        return batch.getLast().getId();
    }
}
