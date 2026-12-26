package com.example.flowoa.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.exception.BusinessException;

/** 终审、升级补录、台账及登记共用同一份办理规则。旧单据缺项或数量不合法时只供查阅。 */
public record ExecutionPlan(boolean seal, String version, List<Item> items) {
    public record Item(int index, String label, int approved, int used) {
        public int remaining() { return approved - used; }
    }

    static Optional<ExecutionPlan> read(ApprovalApplication app, RequestDocuments documents, Map<Integer, Long> totals) {
        boolean seal = app.getType() == ApplicationType.SEAL;
        if (!seal && app.getType() != ApplicationType.PROCUREMENT) return Optional.empty();
        try {
            var data = documents.decode(app.getBusinessData());
            if (data == null) return Optional.empty();
            var items = new ArrayList<Item>();
            if (seal) {
                if (data.getDocument() == null || data.getDocument().isBlank()) return Optional.empty();
                items.add(item(0, data.getCategory(), data.getCopies(), totals));
            } else {
                var lines = data.getLines();
                if (lines == null || lines.isEmpty()) return Optional.empty();
                for (var line : lines) {
                    if (line == null) return Optional.empty();
                    items.add(item(items.size(), line.getItem(), line.getQuantity(), totals));
                }
            }
            if (totals.keySet().stream().anyMatch(i -> i < 0 || i >= items.size())) return Optional.empty();
            return Optional.of(new ExecutionPlan(seal, data.getDocument(), List.copyOf(items)));
        } catch (BusinessException invalidHistory) {
            return Optional.empty();
        }
    }

    static String quantity(String value, String label) {
        if (value == null || !value.matches("[1-9][0-9]{0,4}")) {
            throw new BusinessException(label + "应为 1 至 99999 的整数");
        }
        return value;
    }

    private static Item item(int index, String label, String count, Map<Integer, Long> totals) {
        int approved = Integer.parseInt(quantity(count, "批准数量"));
        long used = totals.getOrDefault(index, 0L);
        if (label == null || label.isBlank() || used < 0 || used > approved) {
            throw new BusinessException("办理记录与批准明细不一致");
        }
        return new Item(index, label, approved, (int) used);
    }

    boolean complete() {
        return items.stream().allMatch(i -> i.remaining() == 0);
    }

    String state() {
        if (complete()) return seal ? "已用印" : "全部到货";
        if (items.stream().anyMatch(i -> i.used() > 0)) return seal ? "部分用印" : "部分到货";
        return seal ? "待用印" : "待收货";
    }
}
