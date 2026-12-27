package com.example.flowoa.service;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.WorkTask;
import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.exception.BusinessException;

/** 任务编辑的字段白名单。既有单项操作和整表编辑共用同一套校验，在持有主任务锁时应用。 */
@Component
class WorkTaskEditor {
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final WorkTaskSources sources;

    WorkTaskEditor(WorkTaskSources sources) {
        this.sources = sources;
    }

    record Change(String action, String details) {}

    static Set<Long> selected(WorkTaskForm form, Long supervisor) {
        var ids = new LinkedHashSet<>(form.getCollaboratorIds());
        ids.remove(null);
        ids.remove(supervisor);
        ids.remove(form.getAssigneeId());
        if (ids.size() > WorkTaskForm.MAX_COLLABORATORS) {
            throw new BusinessException("协作人不能超过 " + WorkTaskForm.MAX_COLLABORATORS + " 人");
        }
        return ids;
    }

    WorkTask create(Employee actor, String key, WorkTaskForm form, Map<Long, Employee> people, Set<Long> ids) {
        var origin = sources.verify(actor.getId(), form.getMeetingId(), form.getMessageId(), form.getApplicationId(), true);
        if (!origin.permits(form.getAssigneeId())) throw new BusinessException("请选择来源范围内的负责人");
        var task = new WorkTask();
        task.setClientId(key);
        task.setTitle(title(form));
        task.setDetails(text(form.getDetails(), 2000));
        task.setDueAt(deadline(form));
        task.setStatus("OPEN");
        task.setCreator(actor);
        task.setAssignee(people.get(form.getAssigneeId()));
        task.setReviewRequired(form.isReviewRequired() && !actor.getId().equals(form.getAssigneeId()));
        task.getCollaborators().addAll(confirmed(ids, people, origin, Set.of()));
        task.setMeetingId(form.getMeetingId());
        task.setMessageId(form.getMessageId());
        task.setApplicationId(form.getApplicationId());
        task.setCreatedAt(LocalDateTime.now());
        task.setUpdatedAt(task.getCreatedAt());
        return task;
    }

    Change edit(WorkTask task, String operation, WorkTaskForm form, Map<Long, Employee> people, Set<Long> selected) {
        boolean content = !"assign".equals(operation);
        boolean assignment = !"edit".equals(operation);
        var title = content ? title(form) : task.getTitle();
        var description = content ? text(form.getDetails(), 2000) : task.getDetails();
        var old = task.getAssignee();
        var next = assignment ? people.get(form.getAssigneeId()) : old;
        boolean transfer = !old.getId().equals(next.getId());
        var due = task.getDueAt();
        boolean reschedule = assignment && (!due.toLocalDate().toString().equals(form.getDueDate())
                || !due.toLocalTime().toString().equals(form.getDueTime()));
        var nextDue = reschedule ? deadline(form) : due;
        var supervisor = task.getSupervisor().getId();
        boolean review = ("update".equals(operation) ? form.isReviewRequired() : task.isReviewRequired())
                && !supervisor.equals(next.getId());

        var currentIds = task.getCollaborators().stream().map(Employee::getId).collect(Collectors.toSet());
        var ids = "update".equals(operation) ? selected : new LinkedHashSet<>(currentIds);
        ids.remove(next.getId());
        boolean team = !currentIds.equals(ids);
        // 来源始终取原记录。已离会的人不能被重新添加，单独修改标题或截止时间不要求重新指派。
        List<Employee> members = List.of();
        if (transfer || team) {
            var origin = sources.existing(task, supervisor, true);
            if (transfer && !origin.permits(next.getId())) throw new BusinessException("请选择来源范围内的负责人");
            if (team) members = confirmed(ids, people, origin, currentIds);
        }

        var changes = new ArrayList<String>();
        if (transfer) changes.add(old.getFullName() + " → " + next.getFullName());
        if (reschedule) changes.add(DATE.format(due) + " → " + DATE.format(nextDue));
        if (!title.equals(task.getTitle())) changes.add("任务名称由「" + task.getTitle() + "」改为「" + title + "」");
        if (!description.equals(task.getDetails())) changes.add(description.isEmpty() ? "已清空任务说明" : "已更新任务说明");
        if (team) {
            changes.add(members.isEmpty() ? "已移除全部协作人" : "协作人调整为" + names(members));
        }
        if (review != task.isReviewRequired()) changes.add(review ? "开启任务验收" : "关闭任务验收");
        if (changes.isEmpty()) throw new BusinessException("任务内容没有变化");

        task.setTitle(title);
        task.setDetails(description);
        task.setDueAt(nextDue);
        task.setAssignee(next);
        task.setReviewRequired(review);
        if (transfer) task.setStatus("OPEN");
        if (team) {
            task.getCollaborators().clear();
            task.getCollaborators().addAll(members);
        }
        String action = transfer ? "转交任务" : reschedule && changes.size() == 1 ? "调整期限" : "修改任务";
        return new Change(action, String.join("\n", changes));
    }

    private List<Employee> confirmed(Set<Long> ids, Map<Long, Employee> people, WorkTaskSources.Origin origin,
                                     Set<Long> currentIds) {
        if (!ids.stream().allMatch(id -> people.containsKey(id) && (currentIds.contains(id) || origin.permits(id)))) {
            throw new BusinessException("协作人不可用，请核对人员范围");
        }
        return ids.stream().map(people::get).toList();
    }

    private String names(List<Employee> employees) {
        String names = employees.stream().limit(5).map(Employee::getFullName).collect(Collectors.joining("、"));
        return employees.size() > 5 ? names + "等 " + employees.size() + " 人" : names;
    }

    private String title(WorkTaskForm form) {
        var title = text(form.getTitle(), 120);
        if (title.isBlank()) throw new BusinessException("请填写任务名称");
        return title;
    }

    private LocalDateTime deadline(WorkTaskForm form) {
        try {
            var time = form.getDueTime();
            var date = form.getDueDate();
            if (time == null || date == null || !time.matches("[0-9]{2}:[0-9]{2}")) throw new DateTimeException("format");
            var due = LocalDate.parse(date).atTime(LocalTime.parse(time));
            if (!due.isAfter(LocalDateTime.now()) || due.getYear() > 9999) throw new BusinessException("截止时间须晚于当前时间");
            return due;
        } catch (DateTimeException e) {
            throw new BusinessException("请填写正确的日期和时间");
        }
    }

    static String text(String value, int limit) {
        String s = value == null ? "" : value.strip();
        if (s.length() > limit) throw new BusinessException("内容不能超过 " + limit + " 字");
        return s;
    }
}
