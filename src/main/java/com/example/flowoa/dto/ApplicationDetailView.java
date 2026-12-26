package com.example.flowoa.dto;

import java.util.ArrayList;
import java.util.List;

import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.ApprovalTask;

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
}
