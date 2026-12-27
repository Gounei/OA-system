package com.example.flowoa.service;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.Bulletin;
import com.example.flowoa.domain.BulletinRecipient;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.Notification;
import com.example.flowoa.dto.BulletinForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.BulletinRecipientRepository;
import com.example.flowoa.repository.BulletinRepository;
import com.example.flowoa.repository.BulletinRepository.DepartmentChoice;
import com.example.flowoa.repository.EmployeeRepository;

@Service
public class BulletinService {
    private final CounterEvictions counters;
    private final BulletinRepository bulletins;
    private final BulletinRecipientRepository receipts;
    private final EmployeeRepository employees;
    private final NotificationService notices;
    private final AuditService audit;

    public BulletinService(BulletinRepository bulletins, BulletinRecipientRepository receipts,
                           EmployeeRepository employees, NotificationService notices, AuditService audit,
                           CounterEvictions counters) {
        this.counters = counters;
        this.bulletins = bulletins;
        this.receipts = receipts;
        this.employees = employees;
        this.notices = notices;
        this.audit = audit;
    }

    public record Inbox(boolean canPublish, boolean sent, String kind, String state,
                        String keyword, Page<BulletinRepository.Row> rows) {}

    public record Detail(Bulletin bulletin, BulletinRecipient recipient,
                         BulletinRecipientRepository.Progress progress, Page<BulletinRecipient> people,
                         String state, int noticesRead) {}

    private static AccessDeniedException denied() {
        return new AccessDeniedException("无权访问该内容");
    }

    private Employee actor(Long id) {
        return employees.findById(id).filter(Employee::isEnabled).orElseThrow(BulletinService::denied);
    }

    private boolean canPublish(Employee actor) {
        return actor.getRole().isBulletinPublisher();
    }

    private PageRequest request(int page) {
        return PageRequest.of(page < 0 || page >= Integer.MAX_VALUE / 10 ? 0 : page, 10);
    }

    @Transactional(readOnly = true)
    public Inbox inbox(Long actorId, String scope, String kind, String state, String keyword, int page) {
        boolean canPublish = canPublish(actor(actorId));
        boolean sent = "sent".equals(scope);
        if (sent && !canPublish) throw denied();
        if (!"NOTICE".equals(kind) && !"POLICY".equals(kind)) kind = "all";
        var filters = sent ? Set.of("active", "withdrawn") : Set.of("pending", "signed", "unread");
        if (state == null || !filters.contains(state)) state = "all";
        String q = keyword == null ? "" : keyword.strip();
        if (q.codePointCount(0, q.length()) > 80) q = q.substring(0, q.offsetByCodePoints(0, 80));
        String term = "%" + q.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        var rows = bulletins.list(actorId, sent, kind, state, term, request(page));
        if (rows.isEmpty() && page > 0 && rows.getTotalElements() > 0)
            rows = bulletins.list(actorId, sent, kind, state, term, request(0));
        return new Inbox(canPublish, sent, kind, state, q, rows);
    }

    /** 只查当前页中本人收到且未撤回的原文。消息已读与原文签收是两个不同的状态。 */
    @Transactional(readOnly = true)
    public Map<Long, BulletinRepository.Row> receiptsFor(Long actorId, List<Notification> messages) {
        var ids = messages.stream().filter(n -> "BULLETIN".equals(n.getSourceType()) && n.getLink() != null)
                .map(Notification::getSourceId).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        return bulletins.receivedByIds(actorId, ids).stream()
                .collect(Collectors.toMap(BulletinRepository.Row::getId, row -> row));
    }

    @Transactional(readOnly = true)
    public List<DepartmentChoice> choices(Long actorId) {
        if (!canPublish(actor(actorId))) throw denied();
        return bulletins.choices();
    }

    private String field(String raw, int length, String name) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty()) throw new BusinessException("请填写" + name);
        if (value.length() > length) throw new BusinessException(name + "不能超过 " + length + " 个字");
        return value;
    }

    private List<DepartmentChoice> selected(BulletinForm form) {
        if ("all".equals(form.getScope())) return List.of();
        if (!"selected".equals(form.getScope()) || form.getDepartments() == null || form.getDepartments().isEmpty())
            throw new BusinessException("请至少选择一个接收部门");
        var keys = new HashSet<>(form.getDepartments());
        if (keys.size() > 100) throw new BusinessException("一次最多选择 100 个部门");
        var selected = bulletins.choices().stream().filter(d -> keys.contains(d.getKey())).toList();
        if (selected.size() != keys.size() || selected.stream().anyMatch(d -> d.getMembers() == 0))
            throw new BusinessException("接收部门已变更或没有在职成员，请重新选择");
        return selected;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long publish(Long actorId, BulletinForm form) {
        var publisher = employees.findByIdForUpdate(actorId).filter(Employee::isEnabled)
                .filter(this::canPublish).orElseThrow(BulletinService::denied);
        if (form.getSubmissionId() == null) throw new BusinessException("表单已失效，请重新打开发布页");
        String key = form.getSubmissionId().toString();
        if (bulletins.existsByPublisherIdAndSubmissionId(actorId, key))
            throw new BusinessException("这份内容已经发布，请在「我发布的」中查看");
        if (!"NOTICE".equals(form.getKind()) && !"POLICY".equals(form.getKind())) throw new BusinessException("请选择内容类型");
        String title = field(form.getTitle(), 120, "标题");
        String content = field(form.getContent(), 10000, "正文");
        var departments = selected(form);
        boolean everyone = "all".equals(form.getScope());
        String audience = everyone ? "全体员工" : departments.stream().map(DepartmentChoice::getName)
                .collect(Collectors.joining("、"));
        List<BulletinRepository.Target> targets = List.of();
        if (!everyone) {
            targets = bulletins.audience(departments.stream().map(DepartmentChoice::getId).toList());
            if (targets.isEmpty()) throw new BusinessException("接收范围内没有在职员工");
            // 在同一次名单查询中复核部门版本，避免人员名单与范围确认之间的部门变更。
            var current = targets.stream().map(t -> t.getDepartmentId() + "/" + t.getDepartmentRevision())
                    .collect(Collectors.toSet());
            if (!current.equals(new HashSet<>(form.getDepartments())))
                throw new BusinessException("接收范围已变更，请重新选择部门");
        }
        var b = bulletins.save(new Bulletin(publisher, key, form.getKind(), title, content, audience, form.isSignatureRequired()));
        String message = b.getPublisherName() + " 发布了新" + b.getLabel()
                + (b.isSignatureRequired() ? "，请阅读原文并签收。" : "，请及时查阅。");
        int count;
        if (everyone) {
            count = bulletins.snapshotEveryone(b.getId());
            if (count == 0) throw new BusinessException("接收范围内没有在职员工");
            counters.allUnread();
        } else {
            count = targets.size();
            for (var target : targets) {
                receipts.save(new BulletinRecipient(b, target.getId(), target.getName(),
                        target.getEmployeeNo(), target.getDepartmentName()));
                counters.unread(target.getId());
            }
        }
        int notified = bulletins.notifyRecipients(b.getId(), b.getLabel() + " · " + title,
                message, "/bulletins/" + b.getId());
        if (notified != count) throw new BusinessException("未能通知全部接收人，请重新发布");
        audit.record(publisher, "发布" + b.getLabel(), b.getLabel(), b.getId(),
                title + " · " + count + " 人 · " + (b.isSignatureRequired() ? "要求签收" : "仅阅读") + " · " + audience);
        return b.getId();
    }

    @Transactional
    @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, key = "#actorId")
    public Detail detail(Long actorId, Long id, String state, int page) {
        var actor = actor(actorId);
        var b = bulletins.forReading(id).orElseThrow(BulletinService::denied);
        boolean author = b.getPublisherId().equals(actorId);
        boolean manage = author && canPublish(actor);
        if (b.getWithdrawnAt() != null && !manage) throw denied();
        var recipient = receipts.lock(id, actorId).orElse(null);
        if (recipient == null && !author) throw denied();
        int noticesRead = 0;
        if (b.getWithdrawnAt() == null && recipient != null && recipient.getReadAt() == null) {
            recipient.read();
            noticesRead = bulletins.readNotice(id, actorId);
        }
        if (!manage) return new Detail(b, recipient, null, null, "all", noticesRead);
        var filters = b.isSignatureRequired() ? Set.of("unread", "pending", "signed") : Set.of("unread");
        if (state == null || !filters.contains(state)) state = "all";
        var people = receipts.progressRows(id, state, request(page));
        if (people.isEmpty() && page > 0 && people.getTotalElements() > 0)
            people = receipts.progressRows(id, state, request(0));
        return new Detail(b, recipient, receipts.progress(id), people, state, noticesRead);
    }

    // 阅读和签收先共享锁定原文，再锁本人收件行。撤回独占原文，过期表单无法补签。
    @Transactional
    public void sign(Long actorId, Long id, long revision) {
        var employee = actor(actorId);
        var b = bulletins.forReading(id).orElseThrow(BulletinService::denied);
        var recipient = receipts.lock(id, actorId).orElseThrow(BulletinService::denied);
        checkActive(b, revision);
        if (!b.isSignatureRequired()) throw new BusinessException("该内容无需签收");
        if (recipient.getReadAt() == null) throw new BusinessException("请先阅读原文再签收");
        if (recipient.getSignedAt() != null) return;
        recipient.sign();
        audit.record(employee, "签收" + b.getLabel(), b.getLabel(), id, b.getTitle());
    }

    private void checkActive(Bulletin b, long revision) {
        if (b.getWithdrawnAt() != null || b.getRevision() != revision)
            throw new BusinessException("内容已撤回或页面已过期，请刷新后查看");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void withdraw(Long actorId, Long id, long revision, String reason) {
        var employee = actor(actorId);
        if (!canPublish(employee)) throw denied();
        var b = bulletins.forWithdrawal(id).orElseThrow(BulletinService::denied);
        if (!b.getPublisherId().equals(actorId)) throw denied();
        checkActive(b, revision);
        b.withdraw(field(reason, 200, "撤回原因"));
        String title = b.getLabel() + "已撤回 · " + b.getTitle();
        bulletins.closeNotices(id, title);
        counters.allUnread();
        for (var reader : receipts.readers(id)) {
            if (!reader.equals(actorId)) {
                notices.notifyEmployee(employees.getReferenceById(reader), title,
                        "发布人已撤回原文，原因：" + b.getWithdrawalReason(), NotificationType.SYSTEM, "/notifications");
            }
        }
        audit.record(employee, "撤回" + b.getLabel(), b.getLabel(), id, b.getTitle() + " · " + b.getWithdrawalReason());
    }
}
