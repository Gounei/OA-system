package com.example.flowoa.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.*;
import com.example.flowoa.dto.EmployeeChoice;
import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.*;

@Service
@Transactional(readOnly = true)
public class WorkTaskSources {
    private final EmployeeRepository employees;
    private final DirectMessageRepository messages;
    private final CalendarEventRepository meetings;
    private final MeetingInviteRepository guests;
    private final ApplicationService applications;

    public WorkTaskSources(EmployeeRepository employees, DirectMessageRepository messages,
                           CalendarEventRepository meetings, MeetingInviteRepository guests,
                           ApplicationService applications) {
        this.employees = employees;
        this.messages = messages;
        this.meetings = meetings;
        this.guests = guests;
        this.applications = applications;
    }

    public record Origin(String label, String url, String suggestion, Set<Long> allowed) {
        boolean permits(Long employeeId) { return allowed == null || allowed.contains(employeeId); }
    }
    public record Editor(Origin origin, Slice<EmployeeChoice> people) {}

    public Editor editor(Long actor, WorkTaskForm form) {
        Origin origin = verify(actor, form.getMeetingId(), form.getMessageId(), form.getApplicationId(), false);
        return new Editor(origin, choices(origin, form.getAssigneeId(), form.getCollaboratorIds()));
    }

    public Slice<EmployeeChoice> choices(Origin origin, Long current, List<Long> collaborators) {
        return choices(origin, current, collaborators, false);
    }

    Slice<EmployeeChoice> existingChoices(Origin origin, WorkTask task) {
        return choices(origin, task.getAssignee().getId(),
                task.getCollaborators().stream().map(Employee::getId).toList(), true);
    }

    private Slice<EmployeeChoice> choices(Origin origin, Long current, List<Long> collaborators, boolean saved) {
        if (origin.allowed() != null) {
            // 仅补齐已保存的成员。离会后可保留或移出原任务，不能凭表单参数扩大候选范围。
            var allowed = new HashSet<>(origin.allowed());
            if (saved) {
                allowed.add(current);
                allowed.addAll(collaborators);
            }
            return new SliceImpl<>(employees.choicesFor(allowed));
        }
        var page = employees.firstChoices();
        if (!page.hasNext()) return page;
        // 远程检索选中的负责人和协作人可能在后续页，回显时一次补齐。
        var extra = new HashSet<Long>();
        if (current != null) extra.add(current);
        if (collaborators != null) collaborators.stream().filter(Objects::nonNull)
                .limit(WorkTaskForm.MAX_COLLABORATORS).forEach(extra::add);
        page.forEach(item -> extra.remove(item.id()));
        if (extra.isEmpty()) return page;
        var choices = new ArrayList<>(employees.choicesFor(extra));
        choices.addAll(page.getContent());
        return new SliceImpl<>(choices, page.getPageable(), true);
    }

    // 提交时从业务表重新确定可指派范围，不接受浏览器传入的来源名称、链接或可见名单。
    Origin verify(Long actor, Long meeting, Long message, Long application, boolean lock) {
        if (Stream.of(meeting, message, application).filter(Objects::nonNull).count() > 1) throw unavailable();
        if (meeting != null) {
            var event = (lock ? meetings.lockById(meeting) : meetings.findById(meeting))
                    .filter(e -> e.isMeeting() && !e.isCancelled() && actor.equals(e.getOrganizer().getId()))
                    .orElseThrow(this::unavailable);
            return meeting(event);
        }
        if (message != null) return chat(actor, message);
        if (application != null) {
            var request = applications.detail(application, actor).getApplication();
            return new Origin("审批跟进 · 仅自己可见", "/applications/" + application,
                    "跟进：" + abbreviate(request.getTitle()), Set.of(actor));
        }
        return new Origin("独立任务", null, "", null);
    }

    private Origin meeting(CalendarEvent event) {
        var ids = new HashSet<Long>();
        ids.add(event.getOrganizer().getId());
        guests.findByEventIdOrderById(event.getId()).stream()
                .filter(g -> !"DECLINED".equals(g.getResponse())).forEach(g -> ids.add(g.getEmployee().getId()));
        return new Origin("会议 · " + event.getTitle(), "/calendar/events/" + event.getId(), "", ids);
    }

    private Origin chat(Long actor, Long id) {
        var message = messages.findById(id).orElseThrow(this::unavailable);
        Employee peer;
        if (actor.equals(message.getSender().getId())) peer = message.getRecipient();
        else if (actor.equals(message.getRecipient().getId())) peer = message.getSender();
        else throw unavailable();
        return new Origin("与" + peer.getFullName() + "的私聊", "/chat/" + peer.getId() + "?messageId=" + id,
                abbreviate(message.getBody()), Set.of(actor, peer.getId()));
    }

    // 管理员指派接手人也必须遵守任务原有的成员范围。私聊双方以外的人员不能接手。
    void requireHandover(WorkTask task, Long successor) {
        if (task.getMessageId() != null || task.getApplicationId() != null) {
            throw new BusinessException("有私人来源的任务待交接，请先由原成员完成或调整任务");
        }
        if (task.getMeetingId() != null && task.getCollaborators().stream().noneMatch(p -> successor.equals(p.getId()))) {
            var event = meetings.findById(task.getMeetingId()).orElseThrow(this::unavailable);
            if (event.isCancelled() || !meeting(event).permits(successor)) {
                throw new BusinessException("会议任务请指定该会议的成员接手，或先由原成员处理");
            }
        }
    }

    // 任务可以独立保留。组织者或参会人发生变化后，不再向离会人员返回会议内容。
    Origin existing(WorkTask task, Long actor, boolean lock) {
        var id = task.getMeetingId();
        if (id != null) {
            var event = (lock ? meetings.lockById(id) : meetings.findById(id)).orElseThrow(this::unavailable);
            var source = meeting(event);
            if (event.isCancelled() || !source.permits(actor)) return new Origin("会议任务", null, "", Set.of(actor));
            if (!actor.equals(event.getOrganizer().getId())) {
                return new Origin(source.label(), source.url(), "", Set.of(actor));
            }
            return source;
        }
        if (task.getApplicationId() != null) {
            return new Origin("个人审批跟进", "/applications/" + task.getApplicationId(), "", Set.of(actor));
        }
        return verify(actor, null, task.getMessageId(), null, false);
    }

    private String abbreviate(String text) {
        String line = text.lines().findFirst().orElse("").strip();
        if (line.length() <= 110) return line;
        int end = Character.isHighSurrogate(line.charAt(109)) ? 109 : 110;
        return line.substring(0, end) + "…";
    }

    private BusinessException unavailable() {
        return new BusinessException("来源已失效或无权从该记录创建任务");
    }
}
