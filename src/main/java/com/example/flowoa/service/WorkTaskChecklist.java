package com.example.flowoa.service;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.WorkTask;
import com.example.flowoa.domain.WorkSubtask;
import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.WorkSubtaskRepository;
import com.example.flowoa.service.WorkTaskEditor.Change;

/** 子项的增删、勾选和主任务状态变更都在同一把主任务写锁下执行。 */
@Component
class WorkTaskChecklist {
    private static final int MAX_ITEMS = 100;
    private final WorkSubtaskRepository items;

    WorkTaskChecklist(WorkSubtaskRepository items) {
        this.items = items;
    }

    List<WorkTaskService.Subtask> list(WorkTask task, Long actor, boolean manager) {
        return items.findByTaskIdOrderById(task.getId()).stream()
                .map(item -> new WorkTaskService.Subtask(item.getId(), item.getTitle(), item.getAssignee().getId(),
                        item.getAssignee().getFullName(), item.isDone(),
                        task.isEditable() && (manager || actor.equals(item.getAssignee().getId())))).toList();
    }

    Change change(WorkTask task, Long actor, boolean manager, String operation, WorkTaskForm form,
                  Map<Long, Employee> members) {
        if ("addSubtask".equals(operation) || "updateSubtask".equals(operation)) {
            if (!manager) throw denied();
            String title = WorkTaskEditor.text(form.getSubtaskTitle(), 120);
            if (title.isEmpty()) throw new BusinessException("请填写子任务名称");
            var assignee = members.get(form.getSubtaskAssigneeId());
            if (assignee == null || !assignee.isEnabled()) throw new BusinessException("请选择在职的任务成员");
            if ("updateSubtask".equals(operation)) {
                return update(requireItem(task, form), title, assignee);
            }
            if (items.countByTaskId(task.getId()) >= MAX_ITEMS) {
                throw new BusinessException("单个任务最多添加 " + MAX_ITEMS + " 个子任务");
            }
            items.save(new WorkSubtask(task, title, assignee));
            return new Change("新建子任务", "「" + title + "」由" + assignee.getFullName() + "负责");
        }
        var item = requireItem(task, form);
        if ("deleteSubtask".equals(operation)) {
            if (!manager) throw denied();
            items.delete(item);
            return new Change("删除子任务", item.getTitle());
        }
        if (!manager && !actor.equals(item.getAssignee().getId())) throw denied();
        item.setDone(!item.isDone());
        // 完成记录保留当时的负责人；再次打开时不能把待办发给已离开任务的人员。
        if (!item.isDone() && (!members.containsKey(item.getAssignee().getId()) || !item.getAssignee().isEnabled())) {
            item.setAssignee(task.getAssignee());
        }
        return new Change(item.isDone() ? "完成子任务" : "重开子任务", item.getTitle());
    }

    private WorkSubtask requireItem(WorkTask task, WorkTaskForm form) {
        if (form.getSubtaskId() == null) throw denied();
        return items.findByIdAndTaskId(form.getSubtaskId(), task.getId()).orElseThrow(this::denied);
    }

    private Change update(WorkSubtask item, String title, Employee assignee) {
        if (item.isDone()) throw new BusinessException("请先重开已完成的子任务");
        boolean rename = !item.getTitle().equals(title);
        boolean transfer = !item.getAssignee().getId().equals(assignee.getId());
        if (!rename && !transfer) throw new BusinessException("子任务内容没有变化");
        String note = "「" + item.getTitle() + "」";
        if (rename) note += "更名为「" + title + "」";
        if (transfer) note += "，负责人由" + item.getAssignee().getFullName() + "改为" + assignee.getFullName();
        item.setTitle(title);
        item.setAssignee(assignee);
        return new Change("修改子任务", note);
    }

    void requireFinished(Long taskId) {
        if (items.existsByTaskIdAndDoneFalse(taskId)) throw new BusinessException("请先完成所有子任务");
    }

    // 成员退出后的未完成子项由当前主负责人接手，原完成记录不变。
    int handover(WorkTask task, Map<Long, Employee> members, Long leaving) {
        int count = 0;
        for (var item : items.findByTaskIdOrderById(task.getId())) {
            if (item.isDone()) continue;
            var owner = item.getAssignee();
            if (!members.containsKey(owner.getId()) || owner.getId().equals(leaving) || !owner.isEnabled()) {
                item.setAssignee(task.getAssignee());
                count++;
            }
        }
        return count;
    }

    private BusinessException denied() {
        return new BusinessException("子任务不可用或无权进行该操作");
    }
}
