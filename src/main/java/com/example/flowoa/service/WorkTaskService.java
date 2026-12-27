package com.example.flowoa.service;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.*;
import com.example.flowoa.dto.EmployeeChoice;
import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.WorkTaskLogRepository;
import com.example.flowoa.repository.WorkTaskRepository;

@Service
@Transactional(readOnly = true)
public class WorkTaskService {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final WorkTaskRepository tasks;
    private final WorkTaskLogRepository logs;
    private final EmployeeRepository employees;
    private final WorkTaskSources sources;
    private final NotificationService notifications;
    private final AuditService audit;

    public WorkTaskService(WorkTaskRepository tasks, WorkTaskLogRepository logs, EmployeeRepository employees,
            WorkTaskSources sources, NotificationService notifications, AuditService audit) {
        this.tasks = tasks;
        this.logs = logs;
        this.employees = employees;
        this.sources = sources;
        this.notifications = notifications;
        this.audit = audit;
    }

    public record Action(Long id, String title, String owner, LocalDateTime dueAt, String status) {}
    public record FlowStep(String kind, String label, String actorName, LocalDateTime createdAt,
                           String note, String status, String statusLabel) {}
    public record Detail(WorkTask task, boolean creator, boolean mine, WorkTaskSources.Origin origin,
                         Slice<EmployeeChoice> people, Page<WorkTaskLog> history, List<FlowStep> flow) {}

    // 只认服务端写入的动作。开始、完成和取消时的备注可能来自用户，不能据此推断流转或负责人。
    private record Transition(String kind, String status, boolean systemNote) {
        FlowStep step(WorkTaskLog log) {
            return new FlowStep(kind, log.getAction(), log.getActorName(), log.getCreatedAt(),
                    systemNote && log.getNote() != null ? log.getNote().strip() : "", status, WorkTask.label(status));
        }
    }

    private static final Map<String, Transition> TRANSITIONS = Map.of(
            "新建任务", new Transition("create", "OPEN", true),
            "转交任务", new Transition("transfer", "OPEN", true),
            "收回任务", new Transition("recall", "OPEN", true),
            "开始任务", new Transition("start", "DOING", false),
            "完成任务", new Transition("complete", "DONE", false),
            "取消任务", new Transition("cancel", "CANCELLED", false),
            "重开任务", new Transition("reopen", "OPEN", true));

    public List<Action> meetingActions(Long meetingId, Long actorId) {
        return tasks.actions(meetingId, actorId).stream()
                .map(t -> new Action(t.getId(), t.getTitle(), t.getAssignee().getFullName(),
                        t.getDueAt(), t.getStatusLabel())).toList();
    }

    public Page<WorkTask> list(Long actor, boolean mine, String state, String keyword, int page) {
        return list(actor, mine, state, "late".equals(state) ? "late" : "all", keyword, page);
    }

    public Page<WorkTask> list(Long actor, boolean mine, String state, String due, String keyword, int page) {
        var states = switch (state) {
            case "done" -> List.of("DONE");
            case "cancelled" -> List.of("CANCELLED");
            case "open" -> List.of("OPEN");
            case "doing" -> List.of("DOING");
            default -> List.of("OPEN", "DOING");
        };
        var term = "%" + keyword.strip().toLowerCase(Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        LocalDateTime now = LocalDateTime.now();
        var today = now.toLocalDate().atStartOfDay();
        boolean late = "late".equals(due) && !states.contains("DONE") && !states.contains("CANCELLED");
        var start = "today".equals(due) || "week".equals(due) ? today : null;
        var end = switch (due) {
            case "today" -> today.plusDays(1);
            case "week" -> today.plusDays(7);
            default -> late ? now : null;
        };
        return tasks.list(actor, mine, states, start, end, term,
                PageRequest.of(Math.clamp(page, 0, 1000000), 12));
    }

    public Detail detail(Long actor, Long id, int page) {
        var task = tasks.findById(id).orElseThrow(this::denied);
        var creator = actor.equals(task.getCreator().getId());
        var mine = actor.equals(task.getAssignee().getId());
        if (!mine && !creator) throw denied();
        var origin = sources.existing(task, actor, false);
        var history = logs.findByTaskIdOrderByIdDesc(id, PageRequest.of(Math.clamp(page, 0, 1000000), 20));
        return new Detail(task, creator, mine, origin,
                creator && task.isActive() ? sources.choices(origin, task.getAssignee().getId()) : new SliceImpl<>(List.of()),
                history, flow(id, history));
    }

    private List<FlowStep> flow(Long taskId, Page<WorkTaskLog> history) {
        // 单页任务直接复用已授权的历史。跨页只查该任务的流转动作，按日志编号稳定排序。
        var entries = history.isFirst() && history.isLast() ? history.getContent().reversed()
                : logs.findByTaskIdAndActionInOrderByIdAsc(taskId, TRANSITIONS.keySet());
        return entries.stream().filter(log -> TRANSITIONS.containsKey(log.getAction()))
                .map(log -> TRANSITIONS.get(log.getAction()).step(log)).toList();
    }

    @Transactional
    public Long create(Long actorId, WorkTaskForm form) {
        var people = lockPeople(actorId, form.getAssigneeId());
        var actor = people.get(actorId);
        String key = text(form.getClientId(), 36);
        if (!key.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw new BusinessException("请重新打开新建任务页");
        }
        var previous = tasks.findByCreatorIdAndClientId(actorId, key);
        if (previous.isPresent()) return previous.get().getId();
        var origin = sources.verify(actorId, form.getMeetingId(), form.getMessageId(), form.getApplicationId(), true);
        if (!origin.permits(form.getAssigneeId())) throw denied();
        var task = new WorkTask();
        task.setClientId(key);
        task.setTitle(text(form.getTitle(), 120));
        if (task.getTitle().isEmpty()) throw new BusinessException("请填写任务名称");
        task.setDetails(text(form.getDetails(), 2000));
        task.setDueAt(deadline(form.getDueDate(), form.getDueTime()));
        task.setStatus("OPEN");
        task.setCreator(actor);
        task.setAssignee(people.get(form.getAssigneeId()));
        task.setMeetingId(form.getMeetingId());
        task.setMessageId(form.getMessageId());
        task.setApplicationId(form.getApplicationId());
        task.setCreatedAt(LocalDateTime.now());
        task.setUpdatedAt(task.getCreatedAt());
        tasks.save(task);
        log(task, actor, "新建任务", task.getAssignee().getFullName() + " 负责，" + DATE.format(task.getDueAt()) + " 截止");
        return task.getId();
    }

    @Transactional
    public void change(Long actorId, Long id, long revision, String operation, String note, WorkTaskForm form) {
        boolean assign = "assign".equals(operation);
        // 先按员工 ID 锁定相关账号，再锁任务。避免双方同时办结、取消时，通知外键和任务互相等待。
        var parties = tasks.participants(id, actorId).orElseThrow(this::denied);
        var people = lockPeople(actorId, assign ? form.getAssigneeId() : actorId,
                parties.getCreator(), parties.getAssignee());
        var actor = people.get(actorId);
        var task = tasks.lockById(id).orElseThrow(this::denied);
        boolean creator = actorId.equals(task.getCreator().getId());
        boolean mine = actorId.equals(task.getAssignee().getId());
        if (!creator && !mine) throw denied();
        if (task.getRevision() != revision || !parties.getAssignee().equals(task.getAssignee().getId())) {
            throw new BusinessException("任务已更新，请刷新后重试");
        }
        String details = text(note, 1000);
        String action;
        switch (operation) {
            case "start" -> {
                if (!mine || !"OPEN".equals(task.getStatus())) throw denied();
                task.setStatus("DOING");
                action = "开始任务";
            }
            case "complete" -> {
                if (!mine || !task.isActive()) throw denied();
                task.setStatus("DONE");
                action = "完成任务";
            }
            case "reopen" -> {
                if (!creator || task.isActive()) throw denied();
                if (!task.getAssignee().isEnabled()) task.setAssignee(actor);
                task.setStatus("OPEN");
                action = "重开任务";
                details = task.getAssignee().getFullName() + " 负责";
            }
            case "cancel" -> {
                if (!creator || !task.isActive()) throw denied();
                task.setStatus("CANCELLED");
                action = "取消任务";
            }
            case "comment" -> {
                if (!task.isActive()) throw denied();
                if (details.isEmpty()) throw new BusinessException("请填写进展");
                action = "更新进展";
            }
            case "edit" -> {
                if (!creator || !task.isActive()) throw denied();
                String title = text(form.getTitle(), 120);
                String description = text(form.getDetails(), 2000);
                if (title.isBlank()) throw new BusinessException("请填写任务名称");
                boolean renamed = !title.equals(task.getTitle());
                boolean changed = !description.equals(task.getDetails());
                if (!renamed && !changed) throw new BusinessException("任务名称和说明没有变化");
                action = "修改任务";
                // 记录名称的前后值和说明变更，不复制可能含敏感信息的说明正文。
                details = renamed ? "任务名称由「" + task.getTitle() + "」改为「" + title + "」" : "";
                if (changed) {
                    details += (renamed ? "\n" : "") + (description.isEmpty() ? "已清空任务说明" : "已更新任务说明");
                }
                task.setTitle(title);
                task.setDetails(description);
            }
            case "assign" -> {
                if (!creator || !task.isActive()) throw denied();
                Employee next = people.get(form.getAssigneeId());
                Employee old = task.getAssignee();
                var due = task.getDueAt();
                boolean transfer = !next.getId().equals(old.getId());
                boolean reschedule = !due.toLocalDate().toString().equals(form.getDueDate())
                        || !due.toLocalTime().toString().equals(form.getDueTime());
                if (!transfer && !reschedule) throw new BusinessException("负责人和截止时间没有变化");
                if (reschedule) task.setDueAt(deadline(form.getDueDate(), form.getDueTime()));
                if (transfer) {
                    if (!sources.existing(task, actorId, true).permits(next.getId())) throw denied();
                    task.setAssignee(next);
                    task.setStatus("OPEN");
                    if (!mine) {
                        notifications.workUpdate(old, id, "任务已转交", "你负责的「" + task.getTitle()
                                + "」已转交，无需继续办理。", true);
                    }
                }
                action = transfer ? "转交任务" : "调整期限";
                details = (transfer ? old.getFullName() + " → " + next.getFullName() + "　" : "")
                        + (reschedule ? DATE.format(due) + " → " + DATE.format(task.getDueAt()) : "");
            }
            default -> throw denied();
        }
        log(task, actor, action, details);
    }

    public long pendingReturns(Long person) {
        return tasks.countReturning(person);
    }

    // 仅退回给原创建人，不向交接同事披露私聊或任务内容。自建个人任务保留。
    @Transactional
    public void returnAssignments(Employee person, Employee operator) {
        for (var task : tasks.lockAssigned(person.getId())) {
            notifications.workUpdate(person, task.getId(), null, null, true);
            task.setAssignee(task.getCreator());
            task.setStatus("OPEN");
            log(task, operator, "收回任务", "原负责人已停用，退回创建人");
        }
    }

    private void log(WorkTask task, Employee actor, String action, String note) {
        var now = LocalDateTime.now();
        task.setUpdatedAt(now);
        var item = new WorkTaskLog();
        item.setTask(task);
        item.setAction(action);
        item.setActorName(actor.getFullName());
        item.setNote(note);
        item.setCreatedAt(now);
        logs.save(item);
        audit.record(actor, action, "任务", task.getId(), "负责人编号 " + task.getAssignee().getEmployeeNo());
        var target = actor.getId().equals(task.getAssignee().getId()) ? task.getCreator() : task.getAssignee();
        if (target.isEnabled() && !actor.getId().equals(target.getId())) {
            notifications.workUpdate(target, task.getId(), action + "：" + task.getTitle(),
                    actor.getFullName() + " · " + task.getStatusLabel() + " · " + DATE.format(task.getDueAt()) + " 截止", false);
        }
    }

    private Map<Long, Employee> lockPeople(Long actorId, Long owner, Long... participants) {
        if (owner == null) throw new BusinessException("请选择负责人");
        var ids = new java.util.ArrayList<>(List.of(participants));
        ids.add(actorId);
        ids.add(owner);
        var users = employees.lockParticipants(ids).stream().filter(Employee::isEnabled)
                .collect(Collectors.toMap(Employee::getId, Function.identity()));
        if (!users.containsKey(actorId) || !users.containsKey(owner)) throw new BusinessException("人员不可用，请重新选择");
        return users;
    }

    private LocalDateTime deadline(String date, String time) {
        try {
            if (time == null || date == null || !time.matches("[0-9]{2}:[0-9]{2}")) throw new DateTimeException("format");
            var due = LocalDate.parse(date).atTime(LocalTime.parse(time));
            if (!due.isAfter(LocalDateTime.now()) || due.getYear() > 9999) throw new BusinessException("截止时间须晚于当前时间");
            return due;
        } catch (DateTimeException e) {
            throw new BusinessException("请填写正确的日期和时间");
        }
    }

    private String text(String value, int limit) {
        String s = value == null ? "" : value.strip();
        if (s.length() > limit) throw new BusinessException("内容不能超过 " + limit + " 字");
        return s;
    }

    private BusinessException denied() { return new BusinessException("任务不可用或无权进行该操作"); }
}
