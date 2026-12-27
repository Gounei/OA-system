package com.example.flowoa.web;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.ui.Model;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingRoomRepository;
import com.example.flowoa.repository.RoomBookingRepository;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.EventService;
import com.example.flowoa.service.RoutePlan;
import com.example.flowoa.service.WorkflowService;

/** 日历与申请中心共用选人、忙闲查询和流程预览，补正时恢复原预约快照。 */
@Component
class EventEditor {
    private final EventService events;
    private final MeetingRoomRepository rooms;
    private final EmployeeRepository employees;
    private final RoomBookingRepository bookings;
    private final WorkflowService workflows;
    private final ApplicationService applications;

    EventEditor(EventService events, MeetingRoomRepository rooms, EmployeeRepository employees,
                RoomBookingRepository bookings, WorkflowService workflows, ApplicationService applications) {
        this.applications = applications;
        this.events = events;
        this.rooms = rooms;
        this.employees = employees;
        this.bookings = bookings;
        this.workflows = workflows;
    }

    String create(Long actor, LocalDate date, boolean meeting, boolean roomOnly, Model model) {
        var now = LocalDateTime.now();
        var selected = date == null ? now.toLocalDate() : date;
        var start = selected.atTime(9, 0);
        if (selected.equals(now.toLocalDate()) && start.isBefore(now)) {
            start = now.withSecond(0).withNano(0).plusMinutes(30 - now.getMinute() % 30);
        }
        var form = new EventForm();
        form.setStartDate(start.toLocalDate());
        form.setStartTime(start.toLocalTime().toString());
        form.setEndDate(start.plusHours(1).toLocalDate());
        form.setEndTime(start.plusHours(1).toLocalTime().toString());
        form.setMeeting(meeting);
        return render(actor, null, form, roomOnly, model);
    }

    String revise(Long actor, ApplicationForm request, Model model) {
        var booking = bookings.findByApplicationId(request.getPreviousId()).filter(b -> b.getApplicantId().equals(actor))
                .orElseThrow(() -> new BusinessException("未找到原预约记录"));
        var error = booking.originalError(LocalDateTime.now());
        if (error != null) throw new BusinessException(error);
        var form = booking.toForm();
        if (booking.originalChanged()) {
            // 仅在重新打开补正页时同步原会资料，用户的预约时段、房间和参会人仍来自退回单。
            var current = events.edit(booking.getOriginalEventId(), actor);
            form.setRevision(current.getRevision());
            form.setTitle(current.getTitle());
            form.setLocation(current.getLocation());
            form.setNotes(current.getNotes());
            model.addAttribute("originalChanged", true);
        }
        form.setPreviousId(request.getPreviousId());
        form.setSubmissionId(request.getSubmissionId());
        return render(actor, booking.getOriginalEventId(), form, true, model);
    }

    String render(Long actor, Long id, EventForm form, boolean roomOnly, Model model) {
        model.addAttribute("form", form);
        model.addAttribute("editing", id);
        model.addAttribute("roomOnly", roomOnly);
        if (form.isMeeting()) {
            if (form.getPreviousId() != null) {
                var previous = applications.detail(form.getPreviousId(), actor);
                var source = previous.getApplication();
                if (source.getType() != ApplicationType.ROOM || !source.getApplicant().getId().equals(actor)) {
                    throw new BusinessException("请从本人预约单发起补正");
                }
                model.addAttribute("feedback", previous.getRejectedTask());
            }
            if (form.getSubmissionId() == null) form.setSubmissionId(UUID.randomUUID());
            model.addAttribute("rooms", rooms.findByEnabledTrueOrderByName());
            if (id != null) {
                var view = events.detail(id, actor);
                if (!view.owner() || view.event().isCancelled()) throw new BusinessException("会议已变更，无法编辑");
                model.addAttribute("originalEvent", view.event());
                model.addAttribute("originalGuestIds", view.guests().stream().map(i -> i.getEmployee().getId()).toList());
                if (form.getPreviousId() != null || model.containsAttribute("formError")) {
                    form.setPendingChangeId(bookings.pendingChangeId(id, LocalDateTime.now()).orElse(null));
                }
            }
            try {
                var flow = workflows.getFlow(ApplicationType.ROOM);
                model.addAttribute("currentVersion", flow.getRevision());
                model.addAttribute("threshold", RoutePlan.number(flow.getThresholdValue()));
                model.addAttribute("activeSteps", flow.isEnabled() ? workflows.getStepViews(flow) : List.of());
            } catch (BusinessException unavailable) {
                model.addAttribute("activeSteps", List.of());
            }
        }
        var ids = form.getGuestIds();
        List<Employee> people = ids == null || ids.isEmpty() ? List.of() :
                employees.findByEnabledTrueAndIdInAndIdNot(ids.stream().limit(50).toList(), actor);
        if (form.getPreviousId() != null && ids != null && people.size() != ids.size()) {
            var active = people.stream().map(Employee::getId).toList();
            form.setGuestIds(ids.stream().filter(active::contains).toList());
        }
        model.addAttribute("people", people);
        model.addAttribute("units", employees.activeUnits(actor));
        return "calendar/form";
    }
}
