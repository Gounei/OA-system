package com.example.flowoa.dto;

/**
 * 流程步骤的只读视图，作为 Redis 缓存值使用。
 */
public class FlowStepView {

    private int stepOrder;
    private String stepName;
    private String approverRole;
    private String approverLabel;

    public FlowStepView() {
    }

    public FlowStepView(int stepOrder, String stepName, String approverRole, String approverLabel) {
        this.stepOrder = stepOrder;
        this.stepName = stepName;
        this.approverRole = approverRole;
        this.approverLabel = approverLabel;
    }

    public int getStepOrder() {
        return stepOrder;
    }

    public void setStepOrder(int stepOrder) {
        this.stepOrder = stepOrder;
    }

    public String getStepName() {
        return stepName;
    }

    public void setStepName(String stepName) {
        this.stepName = stepName;
    }

    public String getApproverRole() {
        return approverRole;
    }

    public void setApproverRole(String approverRole) {
        this.approverRole = approverRole;
    }

    public String getApproverLabel() {
        return approverLabel;
    }

    public void setApproverLabel(String approverLabel) {
        this.approverLabel = approverLabel;
    }

    private String route = "BOTH";

    public String getRoute() { return route; }
    public void setRoute(String route) { this.route = route; }
}
