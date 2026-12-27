package com.example.flowoa.service;

import static com.example.flowoa.service.WorkTaskEditor.DATE;
import static com.example.flowoa.service.WorkTaskEditor.text;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.WorkTask;
import com.example.flowoa.domain.WorkTaskLog;
import com.example.flowoa.dto.EmployeeChoice;
import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.WorkTaskLogRepository;
import com.example.flowoa.repository.WorkTaskRepository;
import com.example.flowoa.service.WorkTaskEditor.Change;

@Service
@Transactional(readOnly = true)
public class WorkTaskService {
    private final TaskBoardService board;
    private final WorkTaskEditor editor;
    private final WorkTaskChecklist checklist;
    private final WorkTaskRepository tasks;
    private final WorkTaskLogRepository logs;
    private final EmployeeRepository employees;
    private final WorkTaskSources sources;
    private final NotificationService notifications;
    private final AuditService audit;

    public WorkTaskService(WorkTaskRepository tasks, WorkTaskLogRepository logs, EmployeeRepository employees,
            WorkTaskSources sources, NotificationService notifications, AuditService audit,
            TaskBoardService board, WorkTaskEditor editor, WorkTaskChecklist checklist) {
        this.board = board;
        this.editor = editor;
        this.checklist = checklist;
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
    public record Member(Long id, String name, String employeeNo) {
        static Member of(Employee employee) {
            return new Member(employee.getId(), employee.getFullName(), employee.getEmployeeNo());
        }
    }
    public record Subtask(Long id, String title, Long assigneeId, String assigneeName, boolean done, boolean canToggle) {}
    public record Detail(WorkTask task, boolean supervisor, boolean mine, WorkTaskSources.Origin origin,
                         Slice<EmployeeChoice> people, Page<WorkTaskLog> history, List<FlowStep> flow,
                         boolean collaborator, List<Member> collaborators, List<Member> members, List<Subtask> subtasks,
                         int completedCount) {}

    // 只认服务端写入的动作。开始、完成和取消时的备注可能来自用户，不能据此推断流转或负责人。
    private record Transition(String kind, String status, boolean showNote) {
        FlowStep step(WorkTaskLog log) {
            // 流转只展示交接双方或简短的验收意见，完整变更和多行意见留在进展记录中。
            String summary = showNote && log.getNote() != null ? log.getNote().strip() : "";
            if ("transfer".equals(kind)) summary = summary.lines().findFirst().orElse("");
            summary = summary.replaceAll("\\s+", " ");
            if (summary.codePointCount(0, summary.length()) > 80) {
                summary = summary.substring(0, summary.offsetByCodePoints(0, 80)) + "…";
            }
            return new FlowStep(kind, log.getAction(), log.getActorName(), log.getCreatedAt(), summary,
                    status, WorkTask.label(status));
        }
    }

    private static final Map<String, Transition> TRANSITIONS = Map.of(
            "新建任务", new Transition("create", "OPEN", true),
            "转交任务", new Transition("transfer", "OPEN", true),
            "收回任务", new Transition("recall", "OPEN", true),
            "开始任务", new Transition("start", "DOING", false),
            "提交验收", new Transition("review", "REVIEW", true),
            "验收通过", new Transition("accept", "DONE", true),
            "验收退回", new Transition("return", "DOING", true),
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
        return board.list(actor, mine ? "mine" : "created", state, due, keyword, page);
    }

    public Detail detail(Long actor, Long id, int page) {
        var task = tasks.findById(id).orElseThrow(this::denied);
        var supervisor = actor.equals(task.getSupervisor().getId());
        var mine = actor.equals(task.getAssignee().getId());
        var team = members(task);
        if (!team.containsKey(actor) || !team.get(actor).isEnabled()) throw denied();
        var origin = sources.existing(task, actor, false);
        var history = logs.findByTaskIdOrderByIdDesc(id, PageRequest.of(Math.clamp(page, 0, 1000000), 20));
        var collaborators = task.getCollaborators().stream().map(Member::of).sorted(Comparator.comparing(Member::id)).toList();
        var members = team.values().stream().filter(Employee::isEnabled).map(Member::of).toList();
        var items = checklist.list(task, actor, supervisor || mine);
        var choices = supervisor && task.isEditable()
                ? sources.existingChoices(origin, task)
                : new SliceImpl<EmployeeChoice>(List.of());
        return new Detail(task, supervisor, mine, origin, choices, history, flow(id, history),
                !supervisor && !mine, collaborators, members, items, (int) items.stream().filter(Subtask::done).count());
    }

    private List<FlowStep> flow(Long taskId, Page<WorkTaskLog> history) {
        // 单页任务直接复用已授权的历史。跨页只查该任务的流转动作，按日志编号稳定排序。
        var entries = history.isFirst() && history.isLast() ? history.getContent().reversed()
                : logs.findByTaskIdAndActionInOrderByIdAsc(taskId, TRANSITIONS.keySet());
        return entries.stream().filter(log -> TRANSITIONS.containsKey(log.getAction()))
                .map(log -> TRANSITIONS.get(log.getAction()).step(log)).toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long create(Long actorId, WorkTaskForm form) {
        var selected = WorkTaskEditor.selected(form, actorId);
        var people = lockPeople(actorId, form.getAssigneeId(), new ArrayList<>(selected));
        var actor = people.get(actorId);
        String key = text(form.getClientId(), 36);
        if (!key.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw new BusinessException("请重新打开新建任务页");
        }
        var previous = tasks.findByCreatorIdAndClientId(actorId, key);
        if (previous.isPresent()) return previous.get().getId();
        var task = editor.create(actor, key, form, people, selected);
        tasks.save(task);
        log(task, actor, "新建任务", task.getAssignee().getFullName() + " 负责，" + DATE.format(task.getDueAt()) + " 截止"
                + (task.isReviewRequired() ? "，由创建人验收" : ""));
        return task.getId();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void change(Long actorId, Long id, long revision, String operation, String note, WorkTaskForm form) {
        boolean assigning = "assign".equals(operation) || "update".equals(operation);
        // 先按员工 ID 锁定新旧成员，再锁任务，最后重查身份和版本。避免并发转交时沿用旧名单。
        var parties = tasks.participants(id, actorId).orElseThrow(this::denied);
        if (assigning && (form == null || !actorId.equals(parties.getSupervisor()))) throw denied();
        var selected = "update".equals(operation) ? WorkTaskEditor.selected(form, actorId) : Set.<Long>of();
        var ids = new ArrayList<>(tasks.collaboratorIds(id));
        ids.add(parties.getSupervisor());
        ids.add(parties.getAssignee());
        ids.addAll(selected);
        var people = lockPeople(actorId, assigning ? form.getAssigneeId() : actorId, ids);
        var actor = people.get(actorId);
        var task = tasks.lockById(id).orElseThrow(this::denied);
        var before = members(task);
        var originalTitle = task.getTitle();
        if (!before.containsKey(actorId)) throw denied();
        if (task.getRevision() != revision || !parties.getAssignee().equals(task.getAssignee().getId())
                || !parties.getSupervisor().equals(task.getSupervisor().getId())) {
            throw new BusinessException("任务已更新，请刷新后重试");
        }
        boolean supervisor = actorId.equals(task.getSupervisor().getId());
        boolean mine = actorId.equals(task.getAssignee().getId());
        String details = text(note, 1000);
        String action;
        switch (operation) {
            case "start" -> {
                if (!mine || !"OPEN".equals(task.getStatus())) throw denied();
                task.setStatus("DOING");
                action = "开始任务";
            }
            case "complete" -> {
                if (!mine || !task.isEditable()) throw denied();
                checklist.requireFinished(id);
                if (task.isReviewRequired()) {
                    if (supervisor || !task.getSupervisor().isEnabled()) {
                        throw new BusinessException("请先安排在职同事验收任务");
                    }
                    task.setStatus("REVIEW");
                    action = "提交验收";
                } else {
                    task.setStatus("DONE");
                    action = "完成任务";
                }
            }
            case "accept", "return" -> {
                if (!supervisor || mine || !task.isReview()) throw denied();
                boolean accept = "accept".equals(operation);
                if (!accept && details.isEmpty()) throw new BusinessException("请填写退回原因");
                task.setStatus(accept ? "DONE" : "DOING");
                action = accept ? "验收通过" : "验收退回";
            }
            case "reopen" -> {
                if (!supervisor || task.isActive()) throw denied();
                if (!task.getAssignee().isEnabled()) task.setAssignee(actor);
                if (actorId.equals(task.getAssignee().getId())) task.setReviewRequired(false);
                task.getCollaborators().removeIf(e -> !e.isEnabled());
                task.setStatus("OPEN");
                action = "重开任务";
                details = task.getAssignee().getFullName() + " 负责";
            }
            case "cancel" -> {
                if (!supervisor || !task.isActive()) throw denied();
                task.setStatus("CANCELLED");
                action = "取消任务";
            }
            case "comment" -> {
                if (!task.isActive()) throw denied();
                if (details.isEmpty()) throw new BusinessException("请填写进展");
                action = "更新进展";
            }
            case "edit", "assign", "update" -> {
                if (!supervisor || !task.isEditable() || form == null) throw denied();
                Change change = editor.edit(task, operation, form, people, selected);
                action = change.action();
                details = change.details();
            }
            case "addSubtask", "updateSubtask", "toggleSubtask", "deleteSubtask" -> {
                if (!task.isEditable() || form == null) throw denied();
                Change change = checklist.change(task, actorId, supervisor || mine, operation, form, before);
                action = change.action();
                details = change.details();
            }
            default -> throw denied();
        }
        if (assigning || "reopen".equals(operation)) {
            var after = members(task);
            var removed = before.values().stream().filter(person -> !after.containsKey(person.getId())).toList();
            if (!removed.isEmpty()) {
                details += handover(task, after, null);
                // 撤去旧链接，不向退出者发送编辑后的标题、说明或新成员信息。
                for (var person : removed) {
                    if (person.getId().equals(parties.getAssignee())) {
                        notifications.workUpdate(person, id, "任务已转交", "你负责的「" + originalTitle + "」已转交，无需继续办理。", true);
                    } else {
                        notifications.workUpdate(person, id, null, null, true);
                    }
                }
            }
        }
        log(task, actor, action, details);
    }

    record Handover(long returning, long reviews, long shared, long privateTasks, Set<Long> conflicts) {}

    private enum Transfer { RECALL, REVIEWER, OWNER, MEMBER }

    // 只让无验收要求的任务退回在职管理人。个人备忘不进入交接范围。
    private Transfer transfer(Long leaving, Long supervisor, Long assignee, boolean review, boolean available) {
        if (leaving.equals(assignee)) {
            return !review && available && !leaving.equals(supervisor) ? Transfer.RECALL : Transfer.OWNER;
        }
        if (review && leaving.equals(supervisor)) return Transfer.REVIEWER;
        return Transfer.MEMBER;
    }

    Handover preview(Long person) {
        long returning = 0, reviews = 0, shared = 0, restricted = 0;
        var conflicts = new HashSet<Long>();
        for (var row : tasks.impact(person)) {
            switch (transfer(person, row.getSupervisor(), row.getAssignee(), row.getReview(), row.getAvailable())) {
                case RECALL -> returning++;
                case REVIEWER -> {
                    if (row.getRestricted()) { restricted++; continue; }
                    reviews++;
                    conflicts.add(row.getAssignee());
                }
                case OWNER -> {
                    if (row.getRestricted()) { restricted++; continue; }
                    shared++;
                    if (row.getReview()) conflicts.add(row.getSupervisor());
                }
                case MEMBER -> { }
            }
        }
        return new Handover(returning, reviews, shared, restricted, Set.copyOf(conflicts));
    }

    @Transactional
    void handoverAssignments(Employee person, Employee operator, Employee successor) {
        var id = person.getId();
        for (var task : tasks.lockAffected(id)) {
            var supervisor = task.getSupervisor();
            var owner = task.getAssignee().getId();
            var transfer = transfer(id, supervisor.getId(), owner, task.isReviewRequired(), supervisor.isEnabled());
            String action;
            String details;
            if (transfer == Transfer.REVIEWER || transfer == Transfer.OWNER) {
                if (successor == null || !successor.isEnabled() || id.equals(successor.getId())
                        || operator.getId().equals(successor.getId())) {
                    throw new BusinessException("请指定其他在职同事接手任务");
                }
                if (task.isReviewRequired() && (owner.equals(successor.getId())
                        || supervisor.getId().equals(successor.getId()))) {
                    throw new BusinessException("任务负责人和验收人不能相同，请更换接手人");
                }
                sources.requireHandover(task, successor.getId());
                task.getCollaborators().removeIf(e -> successor.getId().equals(e.getId()));
                details = person.getFullName() + " → " + successor.getFullName();
                if (transfer == Transfer.REVIEWER) {
                    task.setSupervisor(successor);
                    action = "转交验收";
                } else {
                    if (id.equals(supervisor.getId()) || !supervisor.isEnabled()) task.setSupervisor(successor);
                    task.setAssignee(successor);
                    task.setStatus("OPEN");
                    action = "转交任务";
                }
            } else if (transfer == Transfer.RECALL) {
                task.setAssignee(supervisor);
                task.setStatus("OPEN");
                action = "收回任务";
                details = "原负责人已停用，退回" + supervisor.getFullName();
            } else {
                boolean removed = task.getCollaborators().removeIf(e -> id.equals(e.getId()));
                action = removed ? "调整协作人" : "修改任务";
                details = person.getFullName() + "已停用";
            }
            int moved = checklist.handover(task, members(task), id);
            if (transfer == Transfer.MEMBER && id.equals(supervisor.getId()) && moved == 0) continue;
            notifications.workUpdate(person, task.getId(), null, null, true);
            log(task, operator, action, details + handoverNote(moved), id);
        }
    }

    private String handover(WorkTask task, Map<Long, Employee> members, Long leaving) {
        return handoverNote(checklist.handover(task, members, leaving));
    }

    private String handoverNote(int count) {
        return count > 0 ? "\n" + count + " 个未完成子任务已转交给当前负责人" : "";
    }

    private Map<Long, Employee> members(WorkTask task) {
        var result = new LinkedHashMap<Long, Employee>();
        result.put(task.getSupervisor().getId(), task.getSupervisor());
        result.put(task.getAssignee().getId(), task.getAssignee());
        task.getCollaborators().stream().sorted(Comparator.comparing(Employee::getId)).forEach(e -> result.put(e.getId(), e));
        return result;
    }

    private void log(WorkTask task, Employee actor, String action, String note) {
        log(task, actor, action, note, null);
    }

    private void log(WorkTask task, Employee actor, String action, String note, Long leaving) {
        var now = LocalDateTime.now();
        task.setUpdatedAt(now);
        var item = new WorkTaskLog();
        item.setTask(task);
        item.setAction(action);
        item.setActorName(actor.getFullName());
        item.setNote(note);
        item.setCreatedAt(now);
        logs.save(item);
        audit.record(actor, action, "任务", task.getId(), "负责人编号 " + task.getAssignee().getEmployeeNo()
                + (task.isReviewRequired() ? "，验收人编号 " + task.getSupervisor().getEmployeeNo() : ""));
        for (var target : members(task).values()) {
            if (!target.isEnabled() || actor.getId().equals(target.getId()) || target.getId().equals(leaving)) continue;
            notifications.workUpdate(target, task.getId(), action + "：" + task.getTitle(),
                    actor.getFullName() + " · " + task.getStatusLabel() + " · " + DATE.format(task.getDueAt()) + " 截止", false);
        }
    }

    private Map<Long, Employee> lockPeople(Long actorId, Long owner, List<Long> ids) {
        if (owner == null) throw new BusinessException("请选择负责人");
        ids.add(actorId);
        ids.add(owner);
        var users = employees.lockParticipants(ids).stream().filter(Employee::isEnabled)
                .collect(Collectors.toMap(Employee::getId, Function.identity()));
        if (!users.containsKey(actorId) || !users.containsKey(owner)) throw new BusinessException("人员不可用，请重新选择");
        return users;
    }

    private BusinessException denied() {
        return new BusinessException("任务不可用或无权进行该操作");
    }
}
