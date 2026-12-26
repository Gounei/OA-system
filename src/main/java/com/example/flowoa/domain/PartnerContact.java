package com.example.flowoa.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "partner_contacts", indexes = @Index(columnList = "direction,archived,company"))
public class PartnerContact {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Version
    private long revision;
    @ManyToOne(optional = false)
    private Employee owner;
    private Long departmentId;
    @Column(length = 12, nullable = false)
    private String direction;
    @Column(length = 12, nullable = false)
    private String visibility;
    @Column(length = 100, nullable = false)
    private String company;
    @Column(length = 50, nullable = false)
    private String name;
    @Column(length = 60)
    private String position;
    @Column(length = 30)
    private String phone;
    @Column(length = 120)
    private String email;
    @Column(length = 300)
    private String notes;
    private boolean archived;

    public Long getId() { return id; }
    public long getRevision() { return revision; }
    public void setRevision(long revision) { this.revision = revision; }

    public Employee getOwner() { return owner; }
    public void setOwner(Employee owner) { this.owner = owner; }

    public Long getDepartmentId() { return departmentId; }
    public void setDepartmentId(Long departmentId) { this.departmentId = departmentId; }

    public String getDirection() { return direction; }
    public void setDirection(String direction) { this.direction = direction; }

    public String getVisibility() { return visibility; }
    public void setVisibility(String visibility) { this.visibility = visibility; }

    public String getCompany() { return company; }
    public void setCompany(String company) { this.company = company; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getPosition() { return position; }
    public void setPosition(String position) { this.position = position; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public boolean isArchived() { return archived; }
    public void setArchived(boolean archived) { this.archived = archived; }

    public String getVisibilityLabel() {
        return switch (visibility) {
            case "COMPANY" -> "全公司";
            case "DEPARTMENT" -> "本部门";
            default -> "仅自己";
        };
    }
}
