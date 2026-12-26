package com.example.flowoa.dto;

/**
 * 审批操作结果，用于控制器页面提示和流程结束判断。
 */
public class ApprovalDecisionResult {

    private final Long applicationId;
    private final boolean approved;
    private final boolean finished;

    public ApprovalDecisionResult(Long applicationId, boolean approved, boolean finished) {
        this.applicationId = applicationId;
        this.approved = approved;
        this.finished = finished;
    }

    public Long getApplicationId() {
        return applicationId;
    }

    public boolean isApproved() {
        return approved;
    }

    public boolean isFinished() {
        return finished;
    }

    private boolean waitingForOthers;

    public boolean isWaitingForOthers() { return waitingForOthers; }
    public void setWaitingForOthers(boolean waiting) { waitingForOthers = waiting; }
}
