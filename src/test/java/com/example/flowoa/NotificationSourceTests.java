package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.config.NotificationSourceMigration;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Notification;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.BulletinForm;
import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalRouting;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.BulletinService;
import com.example.flowoa.service.ChatService;
import com.example.flowoa.service.WorkTaskService;
import com.example.flowoa.service.WorkflowService;

/** 将不同单据、通知类型和收件人的展示链接改成相同值，检验业务关联仍各自独立。 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class NotificationSourceTests {
    @Autowired private NotificationSourceMigration migration;
    @Autowired private EmployeeRepository employees;
    @Autowired private NotificationRepository notices;
    @Autowired private ApplicationService applications;
    @Autowired private ApprovalService approvals;
    @Autowired private ChatService chat;
    @Autowired private ApprovalRouting routing;
    @Autowired private WorkflowService flows;
    @Autowired private WorkTaskService tasks;
    @Autowired private BulletinService bulletins;
    @Autowired private EntityManager em;

    private Employee person(String name) {
        return employees.findByUsername(name).orElseThrow();
    }

    private Long user(String name) {
        return person(name).getId();
    }

    private Notification reload(Long id) {
        em.flush();
        em.clear();
        return notices.findById(id).orElseThrow();
    }

    private Notification legacy(Employee recipient, String link) {
        var n = new Notification();
        n.setRecipient(recipient);
        n.setTitle("历史通知");
        n.setContent("更新前的通知");
        n.setType(NotificationType.SYSTEM);
        n.setLink(link);
        return notices.save(n);
    }

    @Test
    void demoInboxIsLinkedOnFirstStartup() {
        var seeded = notices.findAll().stream().filter(n -> n.getType() == NotificationType.TODO).toList();
        assertThat(seeded).isNotEmpty().allSatisfy(n -> {
            assertThat(n.getSourceType()).isEqualTo("APPLICATION");
            assertThat(n.getSourceId()).isPositive();
        });
    }

    @Test
    void migrationPagesPastOneHundredAndNeverReinterpretsNewDisplayLinks() {
        var employee = person("manager");
        for (int i = 1; i <= 101; i++) legacy(employee, "/tasks/" + i + "#progress");
        var task = legacy(employee, "/tasks/102?tab=activity");
        var post = legacy(employee, "/bulletins/64#sign");
        var closed = legacy(employee, null);
        var unsupported = List.of("/applications/12/revise", "/applications/0", "//tasks/4", "/calendar/1");
        var others = unsupported.stream().map(link -> legacy(employee, link)).toList();
        migration.run(null);
        assertThat(notices.findFirst100BySourceTypeIsNullAndLinkIsNotNullOrderById()).isEmpty();
        assertThat(task.getSourceType()).isEqualTo("TASK");
        assertThat(task.getSourceId()).isEqualTo(102L);
        assertThat(post.getSourceType()).isEqualTo("BULLETIN");
        assertThat(post.getSourceId()).isEqualTo(64L);
        assertThat(closed.getLink()).isNull();
        assertThat(others).allSatisfy(n -> {
            assertThat(n.getSourceType()).isEqualTo("OTHER");
            assertThat(n.getSourceId()).isNull();
        });
        task.setLink("/applications/400");
        migration.run(null);
        var unchanged = reload(task.getId());
        assertThat(unchanged.getSourceType()).isEqualTo("TASK");
        assertThat(unchanged.getSourceId()).isEqualTo(102L);
        assertThat(unchanged.getLink()).isEqualTo("/applications/400");
    }

    private Long expense() {
        var form = new ApplicationForm();
        form.setSubmissionId(UUID.randomUUID());
        form.setType(ApplicationType.EXPENSE);
        form.setTitle("报销交通费");
        form.setReason("出差期间的交通费用");
        form.setAmount(BigDecimal.TEN);
        return applications.submit(user("zhangwei"), form);
    }

    private Long task(Long id, String name) {
        return applications.detail(id, user(name)).getActionableTaskId();
    }

    private void changeLink(Notification n) {
        n.setLink("/notifications?scope=all#detail");
        n.setTitle("移动端提醒");
    }

    private List<Notification> pending(Long id) {
        var rows = notices.approvalReminders(id, null);
        rows.forEach(this::changeLink);
        return rows;
    }

    private void assertClosed(Notification n) {
        assertThat(n.isRead()).isTrue();
        assertThat(n.getLink()).isNull();
        assertThat(n.getType()).isEqualTo(NotificationType.APPROVAL);
    }

    @Test
    void aMigratedReminderClosesButTheSameLinkForAnotherApplicationStaysOpen() {
        var id = expense();
        var other = expense();
        var legacy = notices.approvalReminders(id, null).getFirst();
        legacy.source(null, null, null);
        legacy.setLink("/applications/" + id + "?source=todos#decision");
        migration.run(null);
        assertThat(legacy.getSourceType()).isEqualTo("APPLICATION");
        assertThat(legacy.getSourceId()).isEqualTo(id);
        assertThat(legacy.getApprovalTaskId()).isNull();
        changeLink(legacy);
        var separate = pending(other).getFirst();
        approvals.decide(task(id, "manager"), user("manager"), "approve", "");
        assertClosed(legacy);
        var finance = pending(id);
        var stage = task(id, "finance");
        assertThat(finance).hasSize(2).allMatch(n -> stage.equals(n.getApprovalTaskId()));
        routing.onAccessGranted(person("finance"));
        assertThat(notices.approvalReminders(id, stage)).hasSize(2);
        approvals.decide(stage, user("finance"), "approve", "");
        finance.forEach(this::assertClosed);
        assertThat(pending(other)).containsExactly(separate);
        assertThat(separate.isRead()).isFalse();
        applications.withdraw(other, user("zhangwei"));
        assertClosed(separate);
    }

    @Test
    void coSignersRemindersAndBeforeAfterSignaturesFollowTheirOwnVotes() {
        var flow = flows.toForm(ApplicationType.EXPENSE);
        flow.setStepsText("财务复核|FINANCE|ALL|BOTH");
        flows.update(ApplicationType.EXPENSE, flow, user("admin"));
        var id = expense();
        var a = task(id, "finance");
        var b = task(id, "finance2");
        assertThat(a).isNotNull().isNotEqualTo(b);
        applications.remind(id, user("zhangwei"), a);
        for (String signer : List.of("finance", "finance2")) {
            var cards = chat.history(user(signer), ChatService.APPROVALS, Long.MAX_VALUE).lines();
            assertThat(cards).filteredOn(line -> id.equals(line.result().applicationId())).singleElement()
                    .satisfies(line -> assertThat(line.result().taskId()).isEqualTo(task(id, signer)));
        }
        var inbox = pending(id);
        assertThat(inbox).hasSize(4);
        assertThat(inbox).filteredOn(n -> a.equals(n.getApprovalTaskId())).hasSize(2)
                .allMatch(n -> user("finance").equals(n.getRecipient().getId()));
        assertThat(inbox).filteredOn(n -> b.equals(n.getApprovalTaskId())).hasSize(2)
                .allMatch(n -> user("finance2").equals(n.getRecipient().getId()));

        approvals.decide(a, user("finance"), "approve", "");
        var remaining = pending(id);
        assertThat(remaining).hasSize(2).allMatch(n -> b.equals(n.getApprovalTaskId()) && !n.isRead());
        approvals.addSigner(b, user("finance2"), user("admin"), "AFTER", "补充预算审核");
        approvals.addSigner(b, user("finance2"), user("hr"), "BEFORE", "核对出勤情况");
        inbox.forEach(this::assertClosed);
        for (String name : List.of("hr", "finance2", "admin")) {
            Long current = task(id, name);
            var batch = pending(id);
            assertThat(batch).singleElement().satisfies(n -> {
                assertThat(n.getApprovalTaskId()).isEqualTo(current);
                assertThat(n.getRecipient().getId()).isEqualTo(user(name));
            });
            approvals.decide(current, user(name), "approve", "");
            assertClosed(batch.getFirst());
        }
        assertThat(pending(id)).isEmpty();
    }

    private WorkTaskForm assignment(String name) {
        var form = new WorkTaskForm();
        form.setClientId(UUID.randomUUID().toString());
        form.setAssigneeId(user(name));
        form.setTitle("客户资料归档");
        form.setDueDate(LocalDate.now().plusWeeks(1).toString());
        form.setDueTime("15:00");
        return form;
    }

    private Notification reminder(String type, Long id, String recipient) {
        var person = user(recipient);
        return notices.findAll().stream().filter(n -> type.equals(n.getSourceType()) && id.equals(n.getSourceId())
                && person.equals(n.getRecipient().getId())).findFirst().orElseThrow();
    }

    @Test
    void reassignmentClosesOnlyThePreviousAssigneesTaskLinks() {
        var owner = user("zhangwei");
        var id = tasks.create(owner, assignment("manager"));
        var second = tasks.create(owner, assignment("manager"));
        var first = reminder("TASK", id, "manager");
        var untouched = reminder("TASK", second, "manager");
        changeLink(first);
        changeLink(untouched);
        long revision = tasks.detail(owner, id, 0).task().getRevision();
        tasks.change(owner, id, revision, "assign", "", assignment("finance"));
        var old = reload(first.getId());
        assertThat(old.getLink()).isNull();
        assertThat(old.isRead()).isTrue();
        assertThat(reminder("TASK", id, "finance").isRead()).isFalse();
        assertThat(reload(untouched.getId()).isRead()).isFalse();
    }

    private Long publish() {
        var form = new BulletinForm();
        form.setSubmissionId(UUID.randomUUID());
        form.setKind("POLICY");
        form.setScope("all");
        form.setSignatureRequired(true);
        form.setTitle("费用制度");
        form.setContent("外出公务须事先审批。");
        return bulletins.publish(user("hr"), form);
    }

    @Test
    void bulletinReceiptReadAndWithdrawalAreIndependentOfTheDisplayedLink() {
        var id = publish();
        var other = publish();
        var reader = user("zhangwei");
        var first = reminder("BULLETIN", id, "zhangwei");
        var second = reminder("BULLETIN", other, "zhangwei");
        var peer = reminder("BULLETIN", id, "manager");
        changeLink(first);
        changeLink(second);
        changeLink(peer);
        assertThat(bulletins.receiptsFor(reader, List.of(first))).containsOnlyKeys(id);
        var detail = bulletins.detail(reader, id, "all", 0);
        assertThat(detail.noticesRead()).isEqualTo(1);
        assertThat(detail.recipient().getSignedAt()).isNull();
        assertThat(reload(first.getId()).isRead()).isTrue();
        assertThat(reload(peer.getId()).isRead()).isFalse();
        bulletins.withdraw(user("hr"), id, detail.bulletin().getRevision(), "内容需要更新");
        assertThat(reload(first.getId()).getLink()).isNull();
        assertThat(reload(peer.getId()).getLink()).isNull();
        assertThat(reload(second.getId()).isRead()).isFalse();
    }
}
