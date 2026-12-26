package com.example.flowoa.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;

import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.TaskStatus;

public class ApplicationDetailView {

    private ApprovalApplication application;
    private List<ApprovalTask> tasks = new ArrayList<>();
    private Long actionableTaskId;
    private boolean canWithdraw;
    private ApprovalTask rejectedTask;

    public ApprovalApplication getApplication() {
        return application;
    }

    public void setApplication(ApprovalApplication application) {
        this.application = application;
    }

    public List<ApprovalTask> getTasks() {
        return tasks;
    }

    public void setTasks(List<ApprovalTask> tasks) {
        this.tasks = tasks;
    }

    public Long getActionableTaskId() {
        return actionableTaskId;
    }

    public void setActionableTaskId(Long actionableTaskId) {
        this.actionableTaskId = actionableTaskId;
    }

    public boolean isCanWithdraw() {
        return canWithdraw;
    }

    public void setCanWithdraw(boolean canWithdraw) {
        this.canWithdraw = canWithdraw;
    }

    public ApprovalTask getRejectedTask() {
        return rejectedTask;
    }

    public void setRejectedTask(ApprovalTask rejectedTask) {
        this.rejectedTask = rejectedTask;
    }

    private boolean canReadFiles;

    public boolean isCanReadFiles() { return canReadFiles; }
    public void setCanReadFiles(boolean canReadFiles) { this.canReadFiles = canReadFiles; }

    /** 每级只画一个节点，会签节点内分别展示个人状态和意见。 */
    public List<Stage> getStages() {
        return tasks.stream().collect(Collectors.groupingBy(ApprovalTask::getStepOrder, TreeMap::new,
                Collectors.toList())).values().stream().map(Stage::new).toList();
    }

    public record Stage(List<ApprovalTask> members) {
        public ApprovalTask getFirst() { return members.getFirst(); }

        public long getApproved() {
            return members.stream().filter(t -> t.getStatus() == TaskStatus.APPROVED).count();
        }

        public TaskStatus getStatus() {
            for (var status : List.of(TaskStatus.REJECTED, TaskStatus.RETURNED, TaskStatus.PENDING,
                    TaskStatus.WAITING, TaskStatus.CANCELLED)) {
                if (members.stream().anyMatch(t -> t.getStatus() == status)) return status;
            }
            return TaskStatus.APPROVED;
        }
    }
}
