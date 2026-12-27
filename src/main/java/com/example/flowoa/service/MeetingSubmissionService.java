package com.example.flowoa.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.RoomBooking;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.RoomBookingRepository;

/** 日历与申请中心共用的提交入口。预约、审批单和待办在同一个事务中提交。 */
@Service
public class MeetingSubmissionService {
    private final EventService events;
    private final RoomBookingService bookings;
    private final RoomBookingRepository records;
    private final ApplicationService applications;
    private final ApprovalApplicationRepository requests;
    private final EmployeeRepository employees;

    public MeetingSubmissionService(EventService events, RoomBookingService bookings, RoomBookingRepository records,
            ApplicationService applications, ApprovalApplicationRepository requests, EmployeeRepository employees) {
        this.events = events;
        this.bookings = bookings;
        this.records = records;
        this.applications = applications;
        this.requests = requests;
        this.employees = employees;
    }

    public record Result(Long applicationId, Long eventId) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Result save(Long actor, Long eventId, EventForm form) {
        if (form.getRoomId() == null) {
            if (form.getPreviousId() != null) throw new BusinessException("补正预约时请选择会议室");
            return new Result(null, events.save(actor, eventId, form));
        }
        if (!form.isMeeting()) throw new BusinessException("请通过预订会议申请会议室");
        // 与会人可能相互邀请，按照统一的员工编号顺序加锁后再去重、校验时段。
        var participants = new ArrayList<>(guests(form));
        if (participants.size() > 50) throw new BusinessException("最多邀请 50 位参会人");
        participants.add(actor);
        employees.lockParticipants(participants);
        if (form.getSubmissionId() == null) form.setSubmissionId(UUID.randomUUID());
        var existing = requests.findByApplicantIdAndSubmissionId(actor, form.getSubmissionId().toString());
        if (existing.isPresent()) return retry(existing.get(), eventId, form);

        if (form.getPreviousId() != null) {
            var previous = records.findById(form.getPreviousId())
                    .filter(b -> b.getApplicantId().equals(actor) && Objects.equals(b.getOriginalEventId(), eventId))
                    .orElseThrow(() -> new BusinessException("请从原预约单重新发起申请"));
            if (!Objects.equals(form.getRevision(), previous.getOriginalRevision())) {
                throw new BusinessException("原会议已变更，请重新打开会议");
            }
        } else if (!bookings.requiresApproval(actor, eventId, form)) {
            return new Result(null, events.save(actor, eventId, form));
        }

        var booking = bookings.prepare(actor, eventId, form);
        Long id = applications.submitBooking(actor, form, booking);
        bookings.bind(requests.getReferenceById(id), booking);
        return new Result(id, null);
    }

    private Result retry(ApprovalApplication existing, Long eventId, EventForm form) {
        if (existing.getType() == ApplicationType.ROOM && Objects.equals(existing.getPreviousId(), form.getPreviousId())
                && records.findById(existing.getId()).filter(b -> matches(b, eventId, form)).isPresent()) {
            return new Result(existing.getId(), null);
        }
        throw new BusinessException("此表单已经提交，请重新打开会议室预约");
    }

    private boolean matches(RoomBooking b, Long eventId, EventForm form) {
        return !form.isAllDay() && Objects.equals(eventId, b.getOriginalEventId())
                && Objects.equals(form.getRevision(), b.getOriginalRevision())
                && Objects.equals(b.getRoomId(), form.getRoomId()) && b.getTitle().equals(clean(form.getTitle()))
                && b.getStartsAt().toLocalDate().equals(form.getStartDate())
                && b.getEndsAt().toLocalDate().equals(form.getEndDate())
                && b.getStartsAt().toLocalTime().toString().equals(form.getStartTime())
                && b.getEndsAt().toLocalTime().toString().equals(form.getEndTime())
                && b.getLocation().equals(clean(form.getLocation())) && b.getNotes().equals(clean(form.getNotes()))
                && b.getGuestIds().equals(guests(form));
    }

    private static List<Long> guests(EventForm form) {
        return form.getGuestIds() == null ? List.of()
                : form.getGuestIds().stream().filter(Objects::nonNull).distinct().toList();
    }

    private static String clean(String text) {
        return text == null ? "" : text.strip();
    }
}
