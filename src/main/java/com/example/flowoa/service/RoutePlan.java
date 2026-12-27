package com.example.flowoa.service;

import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalFlowStep;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.FlowEditForm;
import com.example.flowoa.exception.BusinessException;

/** 模板只设一个阈值。常规 < T，加审 >= T，通用节点合并到命中路径并保持相对顺序。 */
public record RoutePlan(ApplicationType type, BigDecimal threshold, List<ApprovalFlowStep> steps) {
    public record Selection(String explanation, List<ApprovalFlowStep> steps) {}

    public static RoutePlan parse(ApplicationType type, FlowEditForm form) {
        String raw = form.getThreshold();
        BigDecimal threshold = raw == null || raw.isBlank() ? null : value(type, raw, "阈值");
        List<ApprovalFlowStep> steps = parseSteps(form.getStepsText());
        boolean high = steps.stream().anyMatch(s -> "HIGH".equals(s.getRoute()));
        if (threshold == null && steps.stream().anyMatch(s -> !"BOTH".equals(s.getRoute()))) {
            throw new BusinessException("设置分支节点后必须填写阈值");
        }
        if (threshold != null && !high) throw new BusinessException("请至少设置一个仅加审路径经过的节点");
        var plan = new RoutePlan(type, threshold, steps);
        for (var path : plan.paths()) {
            if (path.isEmpty()) throw new BusinessException("常规和加审路径均须保留审批节点");
            var jointRoles = new HashSet<Role>();
            var names = new HashSet<String>();
            for (var step : path) {
                if (!names.add(step.getStepName())) throw new BusinessException("同一路径存在重名节点，请区分审核职责");
                if (jointRoles.contains(step.getApproverRole())) {
                    throw new BusinessException("全员会签后不能再设置同角色节点，后续将没有独立审批人");
                }
                if (step.isJoint()) jointRoles.add(step.getApproverRole());
            }
        }
        return plan;
    }

    public List<List<ApprovalFlowStep>> paths() {
        return threshold == null ? List.of(steps) : List.of(path(false), path(true));
    }

    private List<ApprovalFlowStep> path(boolean high) {
        return steps.stream().filter(s -> "BOTH".equals(s.getRoute()) ||
                (high ? "HIGH" : "LOW").equals(s.getRoute())).toList();
    }

    public Selection select(ApplicationForm form) {
        if (threshold == null) return select("");
        String raw = switch (type) {
            case EXPENSE, PROCUREMENT -> form.getAmount().toPlainString();
            case LEAVE, TRIP -> String.valueOf(ChronoUnit.DAYS.between(form.getStartDate(), form.getEndDate()) + 1);
            case SEAL -> form.getDetails().getCopies();
            case ROOM -> String.valueOf(form.getRoomSeats());
        };
        return select(raw);
    }

    public Selection select(String raw) {
        if (threshold == null) {
            if (steps.stream().anyMatch(s -> !"BOTH".equals(s.getRoute()))) throw new BusinessException("流程缺少有效阈值");
            return new Selection("固定流程", steps);
        }
        var amount = value(type, raw, type.getConditionLabel());
        boolean high = amount.compareTo(threshold) >= 0;
        var selected = path(high);
        if (selected.isEmpty() || steps.stream().noneMatch(s -> "HIGH".equals(s.getRoute()))
                || steps.stream().anyMatch(s -> !Set.of("LOW", "HIGH", "BOTH").contains(s.getRoute()))) {
            throw new BusinessException("条件配置不完整，请联系管理员");
        }
        String note = (high ? "加审" : "常规") + " · " + number(amount) + (high ? " ≥ " : " < ")
                + number(threshold) + " " + type.getConditionUnit();
        return new Selection(note, selected);
    }

    public static String number(BigDecimal v) { return v == null ? "" : v.stripTrailingZeros().toPlainString(); }

    private static BigDecimal value(ApplicationType type, String raw, String label) {
        if (raw == null || raw.isBlank()) throw new BusinessException("请填写" + label + "以匹配审批路径");
        String v = raw.strip();
        if (!v.matches(type.requiresAmount() ? "[0-9]{1,10}(\\.[0-9]{1,2})?" : "[0-9]{1,5}")) {
            throw new BusinessException(label + (type.requiresAmount() ? "最多保留两位小数" : "应为正整数"));
        }
        BigDecimal amount = new BigDecimal(v);
        if (amount.signum() <= 0 || (type.getConditionLimit() > 0 && amount.intValue() > type.getConditionLimit())) {
            throw new BusinessException(label + "超出允许范围");
        }
        return amount;
    }

    static String encode(List<ApprovalFlowStep> steps) {
        return steps.stream().map(s -> s.getStepName() + "|" + s.getApproverRole().name()
                + "|" + (s.isJoint() ? "ALL" : "ANY") + "|" + s.getRoute()).collect(Collectors.joining("\n"));
    }

    static List<ApprovalFlowStep> parseSteps(String text) {
        if (text == null || text.isBlank()) throw new BusinessException("请配置至少一个审批步骤");
        List<ApprovalFlowStep> steps = new ArrayList<>();
        for (String line : text.split("\\R")) {
            if (line.isBlank()) continue;
            if (steps.size() == 6) throw new BusinessException("审批步骤最多配置 6 个");
            String[] parts = line.strip().split("\\|", -1);
            if ((parts.length != 2 && parts.length != 4) || parts[0].isBlank() || parts[0].strip().length() > 60) {
                throw new BusinessException("请检查第 " + (steps.size() + 1) + " 个节点名称和配置格式");
            }
            var step = new ApprovalFlowStep();
            step.setStepOrder(steps.size() + 1);
            step.setStepName(parts[0].strip());
            try {
                step.setApproverRole(Role.valueOf(parts[1].strip().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new BusinessException("审批角色无效");
            }
            if (step.getApproverRole() == Role.EMPLOYEE) throw new BusinessException("审批角色不能是普通员工");
            if (parts.length == 4) {
                if (!Set.of("ANY", "ALL").contains(parts[2]) || !Set.of("BOTH", "LOW", "HIGH").contains(parts[3])) {
                    throw new BusinessException("每个节点只能选择一种审批方式与适用路径");
                }
                step.setJoint("ALL".equals(parts[2]));
                step.setRoute(parts[3]);
            }
            steps.add(step);
        }
        if (steps.isEmpty()) throw new BusinessException("请配置至少一个审批步骤");
        return steps;
    }
}
