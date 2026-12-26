package com.example.flowoa.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.FulfillmentRepository;

/** 只汇总调用方已获准查看的申请，不改变审批结论或办理权限。 */
@Service
public class FulfillmentService {
    private final FulfillmentRepository repository;
    private final RequestDocuments documents;

    public FulfillmentService(FulfillmentRepository repository, RequestDocuments documents) {
        this.repository = repository;
        this.documents = documents;
    }

    public record Progress(String label, boolean complete, boolean unknown) {
        public String getStateClass() {
            return unknown ? "is-unknown" : (complete ? "is-complete" : "is-open");
        }
    }

    private static final Progress MISSING = new Progress("缺少办理明细", false, true);

    @Transactional(readOnly = true)
    public Map<Long, Progress> summarize(Collection<ApprovalApplication> applications) {
        Map<Long, Progress> result = new HashMap<>();
        Map<Long, ApprovalApplication> tracked = new HashMap<>();
        for (var app : applications) {
            if (app.getStatus() != ApplicationStatus.APPROVED) continue;
            switch (app.getType()) {
                case EXPENSE -> result.put(app.getId(), payment(app));
                case PROCUREMENT, SEAL -> tracked.put(app.getId(), app);
                case LEAVE, TRIP -> { }
            }
        }
        if (tracked.isEmpty()) return result;

        Map<Long, Map<Integer, Long>> totals = new HashMap<>();
        for (var line : repository.totals(tracked.keySet())) {
            totals.computeIfAbsent(line.getApplicationId(), ignored -> new HashMap<>())
                    .put(line.getLineIndex(), line.getQuantity());
        }
        tracked.forEach((id, app) -> result.put(id,
                execution(app.getType(), app.getBusinessData(), totals.getOrDefault(id, Map.of()))));
        return result;
    }

    /** 详情页复用办理表单已读取的明细，避免重复查询和两次读取间的状态差异。 */
    public Progress describe(ApprovalApplication app, ExecutionService.Progress execution) {
        if (app.getStatus() != ApplicationStatus.APPROVED) return null;
        return switch (app.getType()) {
            case EXPENSE -> payment(app);
            case PROCUREMENT, SEAL -> execution == null ? MISSING : new Progress(execution.state(),
                    execution.items().stream().allMatch(item -> item.remaining() == 0), false);
            case LEAVE, TRIP -> null;
        };
    }

    private Progress payment(ApprovalApplication app) {
        if (app.getPaidAt() != null) return new Progress("已付款", true, false);
        if (app.getBusinessData() == null) return new Progress("历史付款待核实", false, true);
        return new Progress("待登记回执", false, false);
    }

    Progress execution(ApplicationType type, String businessData, Map<Integer, Long> totals) {
        try {
            var data = documents.decode(businessData);
            if (data == null) return MISSING;
            boolean seal = type == ApplicationType.SEAL;
            boolean complete = true;
            if (seal) {
                if (data.getDocument() == null || data.getCategory() == null || data.getCopies() == null) return MISSING;
                complete = totals.getOrDefault(0, 0L) == Integer.parseInt(data.getCopies());
            } else {
                if (type != ApplicationType.PROCUREMENT || data.getLines() == null || data.getLines().isEmpty()) return MISSING;
                // 每个品项单独核对，避免不同种类的采购数量相抵。
                for (int i = 0; i < data.getLines().size(); i++) {
                    if (data.getLines().get(i) == null) return MISSING;
                    int approved = Integer.parseInt(data.getLines().get(i).getQuantity());
                    if (totals.getOrDefault(i, 0L) != approved) complete = false;
                }
            }
            if (complete) return new Progress(seal ? "已用印" : "全部到货", true, false);
            if (totals.isEmpty()) return new Progress(seal ? "待用印" : "待收货", false, false);
            return new Progress(seal ? "部分用印" : "部分到货", false, false);
        } catch (BusinessException | NumberFormatException invalidHistory) {
            return MISSING;
        }
    }

    /** 付款台账只为本人或实际经办过的财务显示原单入口，访问详情仍由 ApplicationService 校验。 */
    @Transactional(readOnly = true)
    public Set<Long> readableExpenses(Collection<ApprovalApplication> expenses, Long actor) {
        Set<Long> readable = new HashSet<>();
        Set<Long> others = new HashSet<>();
        for (var app : expenses) {
            if (app.getType() != ApplicationType.EXPENSE || app.getStatus() != ApplicationStatus.APPROVED) continue;
            if (app.getApplicant().getId().equals(actor)) readable.add(app.getId());
            else others.add(app.getId());
        }
        if (!others.isEmpty()) readable.addAll(repository.handled(others, actor));
        return readable;
    }
}
