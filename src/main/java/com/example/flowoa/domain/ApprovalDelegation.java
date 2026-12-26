package com.example.flowoa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.*;

/** 保留设置时的部门与人员快照。历史记录不依赖当前组织关系，也不阻止空部门被删除。 */
@Entity
@Table(name = "approval_delegations", indexes = {
        @Index(name = "ix_delegation_window", columnList = "department_id,revoked_at,ends_at,starts_at"),
        @Index(name = "ix_delegation_manager", columnList = "manager_id,revoked_at"),
        @Index(name = "ix_delegation_delegate", columnList = "delegate_id,revoked_at")
})
public class ApprovalDelegation {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private Long departmentId;
    @Column(nullable = false, length = 80)
    private String departmentName;
    @Column(nullable = false)
    private Long managerId;
    @Column(nullable = false, length = 50)
    private String managerName;
    @Column(nullable = false)
    private Long delegateId;
    @Column(nullable = false, length = 50)
    private String delegateName;
    @Column(nullable = false)
    private LocalDateTime startsAt;
    @Column(nullable = false)
    private LocalDateTime endsAt;
    @Column(length = 200)
    private String reason;
    @Column(nullable = false)
    private LocalDateTime createdAt;
    @Column(nullable = false, length = 50)
    private String createdBy;
    private LocalDateTime revokedAt;
    @Column(length = 50)
    private String revokedBy;

    protected ApprovalDelegation() {}

    public ApprovalDelegation(Department department, LocalDateTime start, LocalDateTime end,
                              String reason, Employee actor, LocalDateTime now) {
        departmentId = department.getId();
        departmentName = department.getName();
        managerId = department.getManager().getId();
        managerName = department.getManager().getFullName();
        delegateId = department.getDelegate().getId();
        delegateName = department.getDelegate().getFullName();
        startsAt = start;
        endsAt = end;
        this.reason = reason;
        createdAt = now;
        createdBy = actor.getFullName();
    }

    public Long getId() { return id; }
    public Long getDepartmentId() { return departmentId; }
    public String getDepartmentName() { return departmentName; }
    public Long getManagerId() { return managerId; }
    public String getManagerName() { return managerName; }
    public Long getDelegateId() { return delegateId; }
    public String getDelegateName() { return delegateName; }
    public LocalDateTime getStartsAt() { return startsAt; }
    public LocalDateTime getEndsAt() { return endsAt; }
    public String getReason() { return reason; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public String getCreatedBy() { return createdBy; }
    public LocalDateTime getRevokedAt() { return revokedAt; }
    public String getRevokedBy() { return revokedBy; }

    public boolean open(LocalDateTime now) {
        return revokedAt == null && endsAt.isAfter(now);
    }

    public String status(LocalDateTime now) {
        if (revokedAt != null) return revokedBy == null ? "已失效" : "已撤销";
        if (!endsAt.isAfter(now)) return "已结束";
        return startsAt.isAfter(now) ? "未开始" : "生效中";
    }

    public void revoke(LocalDateTime now, Employee actor) {
        revokedAt = now;
        revokedBy = actor == null ? null : actor.getFullName();
    }
}
