package com.example.flowoa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.*;

@Entity
@Table(name = "meeting_invites", uniqueConstraints = @UniqueConstraint(columnNames = {"event_id", "employee_id"}),
       indexes = @Index(columnList = "employee_id,response"))
public class MeetingInvite {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    private CalendarEvent event;
    @ManyToOne(optional = false)
    private Employee employee;
    @Column(length = 12, nullable = false)
    private String response;
    private LocalDateTime respondedAt;

    public Long getId() { return id; }
    public CalendarEvent getEvent() { return event; }
    public void setEvent(CalendarEvent event) { this.event = event; }

    public Employee getEmployee() { return employee; }
    public void setEmployee(Employee employee) { this.employee = employee; }

    public String getResponse() { return response; }
    public void setResponse(String response) { this.response = response; }

    public LocalDateTime getRespondedAt() { return respondedAt; }
    public void setRespondedAt(LocalDateTime respondedAt) { this.respondedAt = respondedAt; }

    public String getResponseLabel() {
        return switch (response) {
            case "ACCEPTED" -> "已接受";
            case "DECLINED" -> "已拒绝";
            default -> "待回复";
        };
    }

    public void reset() {
        response = "PENDING";
        respondedAt = null;
    }
}
