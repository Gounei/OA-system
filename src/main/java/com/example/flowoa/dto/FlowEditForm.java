package com.example.flowoa.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class FlowEditForm {

    @NotBlank(message = "请输入流程名称")
    @Size(max = 100, message = "流程名称长度不能超过 100 个字符")
    private String name;

    @Size(max = 300, message = "流程说明长度不能超过 300 个字符")
    private String description;

    private boolean enabled = true;

    @NotBlank(message = "请配置至少一个审批步骤")
    private String stepsText;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getStepsText() {
        return stepsText;
    }

    public void setStepsText(String stepsText) {
        this.stepsText = stepsText;
    }

    private Long revision;
    private String threshold;

    public Long getRevision() { return revision; }
    public void setRevision(Long revision) { this.revision = revision; }

    public String getThreshold() { return threshold; }
    public void setThreshold(String threshold) { this.threshold = threshold; }
}
