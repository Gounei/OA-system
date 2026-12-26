package com.example.flowoa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.*;

/** 每份收件证据冻结到发布时的员工和所在部门，调岗后不重算。 */
@Entity
@Table(name = "bulletin_recipients",
        uniqueConstraints = @UniqueConstraint(name = "uk_bulletin_recipient", columnNames = {"bulletin_id", "employee_id"}),
        indexes = @Index(name = "ix_bulletin_inbox", columnList = "employee_id,signed_at,bulletin_id"))
public class BulletinRecipient {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "bulletin_id", foreignKey = @ForeignKey(name = "fk_recipient_bulletin"))
    private Bulletin bulletin;
    @Column(nullable = false)
    private Long employeeId;
    @Column(nullable = false, length = 50)
    private String employeeName;
    @Column(length = 20)
    private String employeeNo;
    @Column(nullable = false, length = 80)
    private String departmentName;
    private LocalDateTime readAt;
    private LocalDateTime signedAt;

    protected BulletinRecipient() {}

    public BulletinRecipient(Bulletin bulletin, Long id, String name, String number, String department) {
        this.bulletin = bulletin;
        employeeId = id;
        employeeName = name;
        employeeNo = number;
        departmentName = department;
    }

    public void read() {
        if (readAt == null) readAt = LocalDateTime.now();
    }

    public void sign() {
        if (signedAt == null) signedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public Long getEmployeeId() { return employeeId; }
    public String getEmployeeName() { return employeeName; }
    public String getEmployeeNo() { return employeeNo; }
    public String getDepartmentName() { return departmentName; }
    public LocalDateTime getReadAt() { return readAt; }
    public LocalDateTime getSignedAt() { return signedAt; }
}
