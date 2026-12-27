package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.CalendarEvent;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.CalendarEventRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingInviteRepository;
import com.example.flowoa.repository.RoomBookingRepository;

/** 停用与日程交接共用事务。管理员只看到数量，不接触安排内容和参会名单。 */
@Service
public class CalendarHandoverService {
    private final EmployeeRepository employees;
    private final CalendarEventRepository events;
    private final MeetingInviteRepository invites;
    private final EventService calendar;
    private final AuditService audit;
    private final WorkTaskService tasks;
    private final RoomBookingRepository bookings;
    private final ApplicationService applications;
    private final ExecutionHandoverService execution;

    public CalendarHandoverService(EmployeeRepository employees, CalendarEventRepository events,
            MeetingInviteRepository invites, EventService calendar, AuditService audit, WorkTaskService tasks,
            RoomBookingRepository bookings, ApplicationService applications, ExecutionHandoverService execution) {
        this.execution = execution;
        this.applications = applications;
        this.bookings = bookings;
        this.tasks = tasks;
        this.employees = employees;
        this.events = events;
        this.invites = invites;
        this.calendar = calendar;
        this.audit = audit;
    }

    public record Preview(long hosted, long invited, long returning, long inReview, long reviews, long shared,
                          long guestReviews, long privateTasks, List<Employee> candidates, ExecutionHandoverService.Preview execution) {}

    Preview preview(Long person, Long actor) {
        var now = LocalDateTime.now();
        long hosted = events.countHosted(person, now);
        long invited = invites.countByEmployeeIdAndEventCancelledFalseAndEventEndsAtAfter(person, now);
        var work = tasks.preview(person);
        var pending = execution.preview(person);
        boolean needsHandover = hosted + work.reviews() + work.shared() + pending.receipts() > 0;
        List<Employee> candidates = !needsHandover ? List.of() : employees.directory().stream()
                .filter(e -> !e.getId().equals(person) && !e.getId().equals(actor))
                .filter(e -> !work.conflicts().contains(e.getId())).toList();
        return new Preview(hosted, invited, work.returning(), bookings.countInReview(person), work.reviews(), work.shared(),
                bookings.inReviewByGuest(person.toString()).size(), work.privateTasks(), candidates, pending);
    }

    // 同时处理旧版本停用后遗留的申请，防止重新启用时恢复已经释放的占用。
    void releaseBookings(Employee person, Employee actor) {
        applications.withdrawRoomRequests(bookings.inReviewByApplicant(person.getId()), actor,
                "申请人账号停用，撤回在审会议室预约");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void onDisable(Employee person, Employee actor, String action, Employee successor) {
        var now = LocalDateTime.now();
        var affected = events.lockForHandover(person.getId(), now);
        boolean transfer = "transfer".equals(action);
        if (affected.stream().anyMatch(e -> e.getOrganizer().getId().equals(person.getId()))) {
            if (!transfer && !"cancel".equals(action)) {
                throw new BusinessException("该员工还有未结束的会议或共享日程，请选择转交或取消");
            }
            if (transfer && (successor == null || !successor.isEnabled()
                    || successor.getId().equals(person.getId()) || successor.getId().equals(actor.getId()))) {
                throw new BusinessException("请选择其他在职同事接手，不能转交给本人或当前操作人");
            }
        }
        for (var event : affected) {
            if (event.getOrganizer().getId().equals(person.getId())) {
                changeHost(event, actor, person, transfer ? successor : null);
            } else {
                var invite = invites.findByEventIdAndEmployeeId(event.getId(), person.getId()).orElse(null);
                if (invite == null) continue;
                invites.delete(invite);
                calendar.notice(event.getOrganizer(), event, person.getFullName() + " 已停用，邀请已撤回");
                audit.record(actor, "撤回日程邀请", "日程", event.getId(), "员工 " + person.getEmployeeNo() + " 已停用");
            }
            // 参与人变更也更新日程版本，旧编辑页无法重新加回已停用人员。
            event.setUpdatedAt(now);
        }
        applications.returnGuestBookings(bookings.inReviewByGuest(person.getId().toString()), actor);
        tasks.handoverAssignments(person, actor, successor);
        execution.onDisable(person, actor, successor);
    }

    private void changeHost(CalendarEvent event, Employee actor, Employee person, Employee successor) {
        var guests = invites.findByEventIdOrderById(event.getId());
        String type = event.isMeeting() ? "会议" : "日程";
        String detail = "原组织者 " + person.getEmployeeNo();
        if (successor == null) {
            event.setCancelled(true);
            for (var guest : guests) calendar.notice(guest.getEmployee(), event, type + "已取消");
            audit.record(actor, "取消" + type, type, event.getId(), detail + " 停用，已释放时段");
            return;
        }

        // 新组织者若已受邀，其邀请随身份转换移除。其余人的回复和原预订不变。
        event.setOrganizer(successor);
        for (var guest : guests) {
            if (guest.getEmployee().getId().equals(successor.getId())) invites.delete(guest);
            else calendar.notice(guest.getEmployee(), event, type + "组织者已变更");
        }
        calendar.notice(successor, event, "你已接手" + type);
        audit.record(actor, "转交" + type, type, event.getId(), detail + "，新组织者 " + successor.getEmployeeNo());
    }
}
