package com.example.flowoa.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;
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
    private final String custodian;

    public ExecutionService(ApprovalApplicationRepository applications, RequestDocuments documents,
            EmployeeRepository employees, ExecutionEntryRepository entries, AuditService audit,
            NotificationService notifications, @Value("${oa.seal-custodian:}") String custodian) {
        this.applications = applications;
        this.documents = documents;
        this.employees = employees;
        this.entries = entries;
        this.audit = audit;
        this.notifications = notifications;
        this.custodian = custodian;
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
        return !custodian.isBlank() && custodian.equals(username);
    }

    boolean canStamp(ApprovalApplication app, Employee actor) {
        return app.getType() == ApplicationType.SEAL && app.getStatus() == ApplicationStatus.APPROVED
                && actor.isEnabled() && isCustodian(actor.getUsername())
                && !app.getApplicant().getId().equals(actor.getId());
    }

    public record Item(int index, String label, int approved, int used) {
        public int remaining() { return approved - used; }
    }

    public record Progress(boolean seal, boolean authorized, String version, String state, List<Item> items,
                           List<ExecutionEntry> records) {}

    public Progress progress(ApprovalApplication app, Employee actor) {
        boolean seal = app.getType() == ApplicationType.SEAL;
        if ((!seal && app.getType() != ApplicationType.PROCUREMENT)
                || app.getStatus() != ApplicationStatus.APPROVED) return null;
        var data = documents.decode(app.getBusinessData());
        var history = entries.findByApplicationIdOrderByIdDesc(app.getId());
        List<Item> items = new ArrayList<>();
        if (seal) {
            if (data.getCopies() == null || data.getDocument() == null || data.getCategory() == null) return null;
            items.add(new Item(0, data.getCategory(), Integer.parseInt(data.getCopies()), used(history, 0)));
        } else {
            for (var line : data.getLines()) {
                int index = items.size();
                items.add(new Item(index, line.getItem(), Integer.parseInt(line.getQuantity()), used(history, index)));
            }
            if (items.isEmpty()) return null;
        }
        boolean authorized = seal ? canStamp(app, actor)
                : actor.isEnabled() && actor.getId().equals(app.getApplicant().getId());
        boolean done = items.stream().allMatch(i -> i.remaining() == 0);
        String state = done ? (seal ? "已用印" : "全部到货")
                : history.isEmpty() ? (seal ? "待用印" : "待收货") : (seal ? "部分用印" : "部分到货");
        return new Progress(seal, authorized, data.getDocument(), state, items, history);
    }

    private int used(List<ExecutionEntry> history, int index) {
        return history.stream().filter(e -> e.getLineIndex() == index).mapToInt(ExecutionEntry::getQuantity).sum();
    }

    @Transactional(readOnly = true)
    public Page<ApprovalApplication> ledger(Long actorId, boolean seal, int page) {
        var actor = employees.findById(actorId).filter(Employee::isEnabled).orElseThrow();
        Long owner = seal && isCustodian(actor.getUsername()) ? null : actorId;
        return applications.ledger(owner, seal ? ApplicationType.SEAL : ApplicationType.PROCUREMENT,
                ApplicationStatus.APPROVED, PageRequest.of(Math.max(0, page), 10, Sort.by("completedAt").descending()));
    }

    @Transactional
    @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, allEntries = true)
    public void register(Long actorId, Long id, int index, int quantity, String reference, String version) {
        var app = applications.findByIdForUpdate(id).orElseThrow(() -> new BusinessException("单据不存在"));
        var actor = employees.findById(actorId).filter(Employee::isEnabled).orElseThrow();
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
        String action = progress.seal() ? "用印登记" : "采购收货";
        audit.record(actor, action, "申请", id, app.getApplicationNo() + " · " + code + " · 数量 " + quantity);
        if (progress.seal()) {
            notifications.notifyEmployee(app.getApplicant(), "用印登记：" + app.getTitle(),
                    actor.getFullName() + " 已登记用印 " + quantity + " 份。",
                    NotificationType.APPROVAL, "/applications/" + id);
        }
    }
}
