package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.RoomBooking;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.RoomBookingRepository;

/** 申请单与日历之间的事务边界。待审时只保存快照，终审与会议、邀请、通知同时生效。 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class RoomBookingService {
    private final EventService calendar;
    private final RoomBookingRepository bookings;

    public RoomBookingService(EventService calendar, RoomBookingRepository bookings) {
        this.calendar = calendar;
        this.bookings = bookings;
    }

    @Transactional(readOnly = true)
    public boolean requiresApproval(Long actor, Long eventId, EventForm form) {
        return calendar.requiresApproval(actor, eventId, form);
    }

    public RoomBooking prepare(Long actor, Long eventId, EventForm form) {
        return calendar.prepareBooking(actor, eventId, form);
    }

    public void bind(ApprovalApplication app, RoomBooking booking) {
        booking.setApplication(app);
        bookings.saveAndFlush(booking);
    }

    public void checkHold(ApprovalApplication app) {
        if (app.getType() != ApplicationType.ROOM) return;
        var booking = bookings.findById(app.getId())
                .orElseThrow(() -> new BusinessException("未找到预约记录，请退回补正"));
        var now = LocalDateTime.now();
        var originalError = booking.originalError(now);
        if (originalError != null) throw new BusinessException(originalError + "，请驳回申请");
        var error = booking.holdError(now);
        if (error != null) throw new BusinessException(error + "，请退回或驳回申请");
    }

    public void checkReturn(ApprovalApplication app) {
        if (app.getType() != ApplicationType.ROOM) return;
        bookings.findById(app.getId()).map(b -> b.originalError(LocalDateTime.now())).ifPresent(error -> {
            throw new BusinessException(error + "，无法补正，请驳回申请");
        });
    }

    public void confirm(ApprovalApplication app) {
        if (app.getType() != ApplicationType.ROOM || app.getStatus() != ApplicationStatus.PENDING) {
            throw new BusinessException("请选择待审批的会议室预约");
        }
        var booking = bookings.findById(app.getId())
                .orElseThrow(() -> new BusinessException("找不到会议室预约记录，请退回补正"));
        if (booking.getEventId() != null) throw new BusinessException("该会议室预约已生效");
        var event = calendar.confirmBooking(app.getApplicant().getId(), booking);
        booking.setEvent(event);
    }

    @Transactional(readOnly = true)
    public Optional<RoomBooking> forEvent(Long eventId) {
        return bookings.findFirstByEvent_IdAndApplication_StatusOrderByApplicationIdDesc(
                eventId, ApplicationStatus.APPROVED);
    }
}
