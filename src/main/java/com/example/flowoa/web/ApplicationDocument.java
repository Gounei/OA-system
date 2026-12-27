package com.example.flowoa.web;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.ui.Model;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApplicationDetailView;
import com.example.flowoa.dto.BusinessDetail;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApplicationFileRepository;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.CalendarEventRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.RoomBookingRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ExecutionService;
import com.example.flowoa.service.FulfillmentService;
import com.example.flowoa.service.RequestDocuments;

/** 单据页和审批预览共用正文与附件权限，审批预览无需读取抄送名单或加签候选。 */
@Component
public class ApplicationDocument {
    private final ApplicationService applicationService;
    private final RequestDocuments documents;
    private final ApprovalApplicationRepository applications;
    private final ApplicationFileRepository files;
    private final ExecutionService execution;
    private final EmployeeRepository employees;
    private final FulfillmentService fulfillment;
    private final RoomBookingRepository bookings;
    private final CalendarEventRepository events;

    public ApplicationDocument(RequestDocuments documents, ApprovalApplicationRepository applications,
            ApplicationFileRepository files, ExecutionService execution, EmployeeRepository employees,
            FulfillmentService fulfillment, ApplicationService applicationService,
            RoomBookingRepository bookings, CalendarEventRepository events) {
        this.bookings = bookings;
        this.events = events;
        this.applicationService = applicationService;
        this.documents = documents;
        this.applications = applications;
        this.files = files;
        this.execution = execution;
        this.employees = employees;
        this.fulfillment = fulfillment;
    }

    boolean preview(Long id, Long taskId, OaUserDetails user, Model model) {
        ApplicationDetailView view;
        try {
            view = applicationService.detail(id, user.getId());
        } catch (BusinessException denied) {
            return false;
        }
        // 可查阅整份单据的用户也需有权处理这一项具体任务。
        if (!taskId.equals(view.getActionableTaskId())) return false;
        populate(view, user, model);
        model.addAttribute("canAddSigner", !model.containsAttribute("holdError") && view.getTasks().stream()
                .anyMatch(t -> !t.isExtra() && taskId.equals(t.getId())));
        return true;
    }

    void populate(ApplicationDetailView view, OaUserDetails user, Model model) {
        var app = view.getApplication();
        Long id = app.getId();
        boolean owner = app.getApplicant().getId().equals(user.getId());
        model.addAttribute("view", view);
        model.addAttribute("owner", owner);
        if (app.getType() == ApplicationType.ROOM) {
            reservation(app, owner, model);
        }
        ExecutionService.Progress progress = null;
        boolean approvedExecution = app.getStatus() == ApplicationStatus.APPROVED
                && (app.getType() == ApplicationType.PROCUREMENT || app.getType() == ApplicationType.SEAL);
        if (approvedExecution) {
            progress = execution.progress(app, employees.findById(user.getId()).orElseThrow());
            model.addAttribute("progress", progress);
        }
        model.addAttribute("fulfillment", fulfillment.describe(app, progress));
        if ((owner && app.getType() == ApplicationType.TRIP) ||
                ((owner || view.isCanReadFiles()) && app.getTripId() != null)) {
            model.addAttribute("tripSummary", execution.tripSummary(app));
        }
        var data = approvedExecution && progress == null
                ? historicalDetails(app.getBusinessData()) : documents.decode(app.getBusinessData());
        if (!view.isCanReadFiles()) data.getLines().forEach(line -> line.setInvoice(null));
        model.addAttribute("data", data);
        model.addAttribute("files", view.isCanReadFiles() ? files.findAllByApplicationIdOrderById(id) : List.of());
        if (owner) {
            model.addAttribute("revision", applications.findByPreviousId(id).orElse(null));
            if (app.getType() == ApplicationType.TRIP) {
                var related = applications.findByTripIdOrderByCreatedAtDesc(id);
                model.addAttribute("related", related);
                model.addAttribute("relatedFulfillment", fulfillment.summarize(related));
            }
            view.getTasks().stream().filter(task -> task.getStatus() == TaskStatus.PENDING)
                    .findFirst().ifPresent(task -> {
                        model.addAttribute("currentTask", task);
                        model.addAttribute("canRemind", task.getRemindedAt() == null
                                || !task.getRemindedAt().plusMinutes(30).isAfter(LocalDateTime.now()));
                    });
        }
    }

    private void reservation(ApprovalApplication app, boolean owner, Model model) {
        var booking = bookings.findByApplicationId(app.getId())
                .orElseThrow(() -> new BusinessException("未找到会议室预约记录"));
        model.addAttribute("booking", booking);
        var now = LocalDateTime.now();
        String originalError = app.getStatus() == ApplicationStatus.APPROVED ? null : booking.originalError(now);
        if (originalError != null) model.addAttribute("originalError", originalError);
        if (app.getStatus() == ApplicationStatus.PENDING) {
            String error = booking.holdError(now);
            if (error != null) model.addAttribute("holdError", error);
        } else if (originalError != null) {
            model.addAttribute("meetingState", originalError);
        }
        if (booking.getEventId() == null) return;
        events.findById(booking.getEventId()).ifPresent(event -> {
            if (event.isCancelled()) model.addAttribute("meetingState", "会议已取消");
            else if (event.getRoom() == null || !event.getRoom().getId().equals(booking.getRoomId())
                    || !event.getStartsAt().equals(booking.getStartsAt()) || !event.getEndsAt().equals(booking.getEndsAt())) {
                model.addAttribute("meetingState", "会议已变更");
            }
            if (owner && event.getOrganizer().getId().equals(app.getApplicant().getId())) model.addAttribute("roomEvent", event);
        });
    }

    /** 无法办理的历史单仍可核对原申请和审批记录，保留能够正常解析的明细。 */
    private BusinessDetail historicalDetails(String raw) {
        try {
            var data = documents.decode(raw);
            if (data != null && data.getLines() != null && !data.getLines().contains(null)) return data;
        } catch (BusinessException unreadable) {
            // 台账和单据均已标注缺少办理明细。
        }
        return new BusinessDetail();
    }
}
