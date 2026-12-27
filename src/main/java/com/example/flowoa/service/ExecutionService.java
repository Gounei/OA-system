package com.example.flowoa.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.*;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.ExecutionEntryRepository;

/** 办理记录只追加，不能覆盖原始申请、批准数量或审批结论。 */
@Service
public class ExecutionService {
    private final ApprovalApplicationRepository applications;
    private final RequestDocuments documents;
    private final EmployeeRepository employees;
    private final ExecutionEntryRepository entries;
    private final AuditService audit;
    private final NotificationService notifications;
    private final SealCustody seals;

    public ExecutionService(ApprovalApplicationRepository applications, RequestDocuments documents,
            EmployeeRepository employees, ExecutionEntryRepository entries, AuditService audit,
            NotificationService notifications, SealCustody seals) {
        this.applications = applications;
        this.documents = documents;
        this.employees = employees;
        this.entries = entries;
        this.audit = audit;
        this.notifications = notifications;
        this.seals = seals;
    }

    public record TripSummary(BigDecimal pending, BigDecimal approved, BigDecimal paid, BigDecimal over) {}

    TripSummary totals(ApprovalApplication trip, List<ApprovalApplication> expenses) {
        BigDecimal pending = BigDecimal.ZERO, approved = BigDecimal.ZERO, paid = BigDecimal.ZERO;
        for (var bill : expenses) {
            if (bill.getStatus() == ApplicationStatus.PENDING) pending = pending.add(bill.getAmount());
            if (bill.getStatus() == ApplicationStatus.APPROVED) {
                approved = approved.add(bill.getAmount());
                if (bill.getPaidAt() != null) paid = paid.add(bill.getAmount());
            }
        }
        String estimate = documents.decode(trip.getBusinessData()).getEstimate();
        BigDecimal over = estimate == null ? BigDecimal.ZERO
                : approved.add(pending).subtract(new BigDecimal(estimate)).max(BigDecimal.ZERO);
        return new TripSummary(pending, approved, paid, over);
    }

    public TripSummary tripSummary(ApprovalApplication app) {
        var trip = app.getType() == ApplicationType.TRIP ? app : applications.findById(app.getTripId()).orElseThrow();
        return totals(trip, applications.findByTripIdOrderByCreatedAtDesc(trip.getId()));
    }

    public boolean isCustodian(String username) {
        return seals.primary(username);
    }

    boolean canStamp(ApprovalApplication app, Employee actor) {
        return app.getType() == ApplicationType.SEAL && app.getStatus() == ApplicationStatus.APPROVED
                && seals.assigned(app, actor);
    }

    boolean canReceive(ApprovalApplication app, Employee actor) {
        Long owner = app.getExecutionOwnerId() != null ? app.getExecutionOwnerId() : app.getApplicant().getId();
        return app.getType() == ApplicationType.PROCUREMENT && app.getStatus() == ApplicationStatus.APPROVED
                && actor.isEnabled() && actor.getId().equals(owner);
    }

    public record Progress(boolean seal, boolean authorized, String version, String state, List<ExecutionPlan.Item> items,
                           List<ExecutionEntry> records) {}

    public Progress progress(ApprovalApplication app, Employee actor) {
        boolean seal = app.getType() == ApplicationType.SEAL;
        if ((!seal && app.getType() != ApplicationType.PROCUREMENT)
                || app.getStatus() != ApplicationStatus.APPROVED) return null;
        var history = entries.findByApplicationIdOrderByIdDesc(app.getId());
        var totals = new HashMap<Integer, Long>();
        for (var entry : history) totals.merge(entry.getLineIndex(), (long) entry.getQuantity(), Long::sum);
        var plan = ExecutionPlan.read(app, documents, totals).orElse(null);
        if (plan == null) return null;
        boolean authorized = seal ? canStamp(app, actor)
                : canReceive(app, actor);
        return new Progress(seal, authorized, plan.version(), plan.state(), plan.items(), history);
    }

    @Transactional(readOnly = true)
    public Page<ApprovalApplication> ledger(Long actorId, boolean seal, int page) {
        var actor = employees.findById(actorId).filter(Employee::isEnabled)
                .orElseThrow(() -> new BusinessException("当前账号已停用"));
        return applications.ledger(actorId, seal && isCustodian(actor.getUsername()),
                seal ? ApplicationType.SEAL : ApplicationType.PROCUREMENT,
                ApplicationStatus.APPROVED, PageRequest.of(Math.max(0, page), 10, Sort.by("completedAt").descending()));
    }

    @Transactional
    public void register(Long actorId, Long id, int index, int quantity, String reference, String version) {
        var actor = employees.findByIdForUpdate(actorId).filter(Employee::isEnabled)
                .orElseThrow(() -> new BusinessException("当前账号已停用"));
        var app = applications.findByIdForUpdate(id).orElseThrow(() -> new BusinessException("单据不存在"));
        var progress = progress(app, actor);
        if (progress == null || !progress.authorized()) throw new BusinessException("无权登记这份单据");
        if (progress.seal() && !Objects.equals(progress.version(), version)) {
            throw new BusinessException("用印版本与批准文件不一致");
        }
        String code = reference.strip().toUpperCase(Locale.ROOT);
        if (!code.matches("[0-9A-Z_-]{1,64}")) throw new BusinessException("请输入有效的登记编号");
        if (index < 0 || index >= progress.items().size() || quantity < 1) throw new BusinessException("请检查项目和数量");
        for (var entry : progress.records()) {
            if (entry.getLineIndex() == index && entry.getReferenceNo().equals(code)) {
                if (entry.getQuantity() == quantity) return;
                throw new BusinessException("相同批次的登记数量不一致");
            }
        }
        if (quantity > progress.items().get(index).remaining()) throw new BusinessException("本次数量超过批准余量");
        var entry = new ExecutionEntry();
        entry.setApplicationId(id);
        entry.setActorId(actorId);
        entry.setActorName(actor.getFullName());
        entry.setLineIndex(index);
        entry.setReferenceNo(code);
        entry.setQuantity(quantity);
        entry.setRecordedAt(LocalDateTime.now());
        entries.saveAndFlush(entry);
        // 申请行已加锁，库存余量与办理记录在同一事务内改变。按品项逐行计算，不能跨行抵扣。
        app.setExecutionOpen(progress.items().stream()
                .anyMatch(item -> item.remaining() > (item.index() == index ? quantity : 0)));
        String action = progress.seal() ? "用印登记" : "采购收货";
        audit.record(actor, action, "申请", id, app.getApplicationNo() + " · " + code + " · 数量 " + quantity);
        if (progress.seal()) {
            notifications.notifyEmployee(app.getApplicant(), "用印登记：" + app.getTitle(),
                    actor.getFullName() + " 已登记用印 " + quantity + " 份。",
                    NotificationType.APPROVAL, "/applications/" + id);
        }
    }
}
