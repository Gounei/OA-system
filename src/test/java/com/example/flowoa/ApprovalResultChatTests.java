package com.example.flowoa;

import static com.example.flowoa.service.ChatService.APPROVALS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.ChatService;
import com.example.flowoa.service.NotificationService;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ApprovalResultChatTests {
    @Autowired private EmployeeRepository employees;
    @Autowired private ApplicationService applications;
    @Autowired private ApprovalService approvals;
    @Autowired private NotificationRepository notices;
    @Autowired private NotificationService inbox;
    @Autowired private ChatService chat;
    private Long applicant, manager;

    @BeforeEach
    void participants() {
        applicant = employees.findByUsername("wangfang").orElseThrow().getId();
        manager = employees.findByUsername("manager").orElseThrow().getId();
    }

    private Long expense() {
        var form = new ApplicationForm();
        form.setSubmissionId(UUID.randomUUID());
        form.setType(ApplicationType.EXPENSE);
        form.setTitle("客户拜访车费");
        form.setReason("往返客户现场");
        form.setAmount(BigDecimal.TEN);
        return applications.submit(applicant, form);
    }

    private void decide(Long id, Long actor, String decision, String comment) {
        approvals.decide(applications.detail(id, actor).getActionableTaskId(), actor, decision, comment);
    }

    private ChatService.Line card(Long actor, Long id) {
        var lines = chat.history(actor, APPROVALS, Long.MAX_VALUE).lines().stream()
                .filter(line -> id.equals(line.result().applicationId())).toList();
        assertThat(lines).hasSize(1);
        return lines.getFirst();
    }

    private ChatService.Line pending(Long actor, Long id) {
        var line = card(actor, id);
        assertThat(line.result().status()).isEqualTo("PENDING");
        assertThat(line.result().taskId()).isNotNull().isEqualTo(applications.detail(id, actor).getActionableTaskId());
        assertThat(notices.findByIdAndRecipientId(line.id(), actor).orElseThrow().isRead()).isFalse();
        return line;
    }

    private void assertClosed(Long actor, ChatService.Line previous, String reason) {
        var line = card(actor, previous.result().applicationId());
        assertThat(line.id()).isEqualTo(previous.id());
        assertThat(line.result().status()).isEqualTo("CLOSED");
        assertThat(line.result().taskId()).isNull();
        assertThat(line.result().comment()).isNullOrEmpty();
        assertThat(line.body()).doesNotContain(reason);
        assertThat(notices.findByIdAndRecipientId(line.id(), actor).orElseThrow().isRead()).isTrue();
    }

    @Test
    void reminderReplacesTheCardAndCleanupRetainsItOnlyUntilTheTaskCloses() {
        var before = chat.unread(manager);
        var id = expense();
        var original = pending(manager, id);
        applications.remind(id, applicant, original.result().taskId());
        var latest = pending(manager, id);
        assertThat(latest.id()).isGreaterThan(original.id());
        assertThat(latest.result().label()).isEqualTo("催办提醒");
        assertThat(chat.unread(manager)).isEqualTo(before + 1);
        assertThat(chat.approvalCards(manager, List.of(original.id(), latest.id())).lines()).containsExactly(latest);
        assertThat(chat.newer(manager, APPROVALS, original.id()).lines()).containsExactly(latest);
        assertThat(chat.history(manager, APPROVALS, latest.id()).lines()).doesNotContain(original);
        assertThat(chat.search(manager, APPROVALS, "往返客户现场", Long.MAX_VALUE).lines()).containsExactly(latest);
        chat.read(manager, APPROVALS, latest.id());
        assertThat(notices.approvalReminders(id, latest.result().taskId())).hasSize(2).allMatch(n -> n.isRead());
        inbox.clearRead(manager);
        assertThat(card(manager, id)).isEqualTo(latest);
        decide(id, manager, "approve", "已核对");
        assertClosed(manager, latest, "已核对");
        inbox.clearRead(manager);
        assertThat(chat.approvalCards(manager, List.of(original.id(), latest.id())).lines()).isEmpty();
    }

    @Test
    void onlyCardsShowingTheReasonCanMatchIt() {
        var id = expense();
        String term = "往返客户现场";
        var first = pending(manager, id);
        assertThat(chat.search(manager, APPROVALS, term, Long.MAX_VALUE).lines()).containsExactly(first);
        decide(id, manager, "approve", "");
        assertThat(chat.search(manager, APPROVALS, term, Long.MAX_VALUE).lines()).isEmpty();
        var finance = employees.findByUsername("finance").orElseThrow().getId();
        var alternate = employees.findByUsername("finance2").orElseThrow().getId();
        assertThat(chat.search(alternate, APPROVALS, term, Long.MAX_VALUE).lines()).containsExactly(pending(alternate, id));
        decide(id, finance, "reject", "请重新核对");
        assertThat(chat.search(alternate, APPROVALS, term, Long.MAX_VALUE).lines()).isEmpty();
        assertThat(chat.search(applicant, APPROVALS, term, Long.MAX_VALUE).lines()).containsExactly(card(applicant, id));
    }

    @Test
    void revisionChangesEvenWhenClearingAndReceivingOneResultBetweenSyncs() {
        decide(expense(), manager, "reject", "材料不齐");
        var first = chat.sync(applicant, APPROVALS, 0).chats().stream()
                .filter(c -> c.peer().id() == APPROVALS).findFirst().orElseThrow().revision();
        chat.read(applicant, APPROVALS, first.latest());
        inbox.clearRead(applicant);
        decide(expense(), manager, "reject", "金额有误");
        var next = chat.sync(applicant, APPROVALS, first.latest(), true);
        var revision = next.chats().stream().filter(c -> c.peer().id() == APPROVALS).findFirst().orElseThrow().revision();
        assertThat(revision.total()).isEqualTo(first.total());
        assertThat(revision.closed()).isEqualTo(first.closed());
        assertThat(revision.latest()).isGreaterThan(first.latest());
        assertThat(next.batch().lines()).extracting(ChatService.Line::id).containsExactly(revision.latest());
        assertThat(chat.approvalCards(applicant, List.of(first.latest())).lines()).isEmpty();
    }

    @Test
    void onlyTheActiveStageCanActAndAllCandidateCardsCloseInPlace() {
        var finance = employees.findByUsername("finance").orElseThrow().getId();
        var alternate = employees.findByUsername("finance2").orElseThrow().getId();
        long before = chat.unread(manager);
        var id = expense();
        var first = pending(manager, id);
        assertThat(chat.unread(manager)).isEqualTo(before + 1);
        assertThat(chat.history(finance, APPROVALS, Long.MAX_VALUE).lines())
                .noneMatch(line -> id.equals(line.result().applicationId()));

        decide(id, manager, "approve", "行程属实");
        assertThat(chat.unread(manager)).isEqualTo(before);
        assertClosed(manager, first, "行程属实");
        var second = pending(finance, id);
        var other = pending(alternate, id);
        assertThat(other.id()).isNotEqualTo(second.id());
        assertThat(other.result().taskId()).isEqualTo(second.result().taskId());
        assertThat(second.result().taskId()).isNotEqualTo(first.result().taskId());

        String reason = "收款方名称与发票不符";
        decide(id, finance, "reject", reason);
        assertClosed(manager, first, reason);
        assertClosed(finance, second, reason);
        assertClosed(alternate, other, reason);
        assertThat(chat.search(alternate, APPROVALS, reason, Long.MAX_VALUE).lines()).isEmpty();
        var result = card(applicant, id).result();
        assertThat(result.status()).isEqualTo("REJECTED");
        assertThat(result.comment()).isEqualTo(reason);
        assertThat(result.taskId()).isNull();
    }

    @Test
    void refreshOnlyReturnsOwnCardsAndWithdrawalRemovesActions() {
        var id = expense();
        var todo = pending(manager, id);
        var ids = List.of(todo.id());
        assertThat(chat.approvalCards(applicant, ids).lines()).isEmpty();
        assertThat(chat.approvalCards(manager, ids).lines()).containsExactly(todo);
        var initial = chat.sync(manager, APPROVALS, 0).chats().stream()
                .filter(c -> c.peer().id() == APPROVALS).findFirst().orElseThrow().revision();
        applications.withdraw(id, applicant);
        var updated = chat.sync(manager, APPROVALS, todo.id()).chats().stream()
                .filter(c -> c.peer().id() == APPROVALS).findFirst().orElseThrow().revision();
        assertThat(updated.closed()).isEqualTo(initial.closed() + 1);
        assertThat(chat.approvalCards(manager, ids).lines()).singleElement().satisfies(closed -> {
            assertThat(closed.result().canOpen()).isFalse();
            assertThat(closed.result().taskId()).isNull();
            assertThat(closed.result().reason()).isNull();
            assertThat(closed.result().fields()).isEmpty();
        });
    }

    @Test
    void finalApprovalSharesTheOriginalNoticeAndLeavesProgressUnread() {
        long before = chat.unread(applicant);
        var id = expense();
        decide(id, manager, "approve", "行程属实");
        assertThat(chat.sync(applicant, null, 0).chats()).noneMatch(c -> c.peer().id() == APPROVALS);
        assertThat(chat.unread(applicant)).isEqualTo(before);
        var finance = employees.findByUsername("finance").orElseThrow().getId();
        decide(id, finance, "approve", "凭证齐全");

        var sync = chat.sync(applicant, APPROVALS, null, true);
        assertThat(sync.batch().lines()).hasSize(1);
        var line = sync.batch().lines().getFirst();
        assertThat(line.result().applicationId()).isEqualTo(id);
        assertThat(line.result().title()).isEqualTo("客户拜访车费");
        assertThat(line.result().status()).isEqualTo("APPROVED");
        assertThat(sync.chats()).filteredOn(c -> c.peer().id() == APPROVALS).singleElement().satisfies(c -> {
            assertThat(c.unread()).isOne();
            assertThat(c.firstUnread()).isEqualTo(line.id());
        });
        assertThat(chat.unread(applicant)).isEqualTo(before + 1);
        assertThat(chat.newer(applicant, APPROVALS, line.id()).lines()).isEmpty();
        chat.read(applicant, APPROVALS, line.id());
        assertThat(chat.unread(applicant)).isEqualTo(before);
        var rows = notices.findByLinkAndType("/applications/" + id, NotificationType.APPROVAL);
        assertThat(rows).hasSize(2).allMatch(n -> applicant.equals(n.getRecipient().getId()));
        assertThat(rows).filteredOn(n -> n.isRead()).singleElement()
                .satisfies(n -> assertThat(n.getId()).isEqualTo(line.id()));
    }

    @Test
    void rejectionIsPrivateAndOpeningOrClearingTheNoticeUpdatesChat() {
        var id = expense();
        String reason = "票据与出行日期不符";
        var first = pending(manager, id);
        decide(id, manager, "reject", reason);
        var line = chat.history(applicant, APPROVALS, Long.MAX_VALUE).lines().getFirst();
        assertThat(line.result().status()).isEqualTo("REJECTED");
        assertThat(line.result().comment()).isEqualTo(reason);
        assertThat(notices.findByLinkAndType("/applications/" + id, NotificationType.APPROVAL))
                .singleElement().satisfies(n -> assertThat(n.getId()).isEqualTo(line.id()));
        assertThat(chat.search(applicant, APPROVALS, reason, Long.MAX_VALUE).lines()).hasSize(1);
        assertThat(chat.search(manager, APPROVALS, reason, Long.MAX_VALUE).lines()).isEmpty();
        assertClosed(manager, first, reason);
        assertThat(chat.history(applicant, ChatService.COMPANY, Long.MAX_VALUE).lines())
                .noneMatch(m -> m.body().contains(reason) || m.result() != null);
        assertThat(inbox.open(line.id(), applicant)).isEqualTo("/applications/" + id);
        assertThat(chat.sync(applicant, APPROVALS, 0).chats()).filteredOn(c -> c.peer().id() == APPROVALS)
                .singleElement().satisfies(c -> assertThat(c.unread()).isZero());
        inbox.clearRead(applicant);
        assertThat(chat.history(applicant, APPROVALS, Long.MAX_VALUE).lines()).isEmpty();
        assertThat(chat.sync(applicant, null, 0).chats()).noneMatch(c -> c.peer().id() == APPROVALS);
    }

    @Test
    void readBoundaryDoesNotCoverLaterResultsAndAnotherViewerCannotLocateTheMessage() {
        decide(expense(), manager, "reject", "缺少凭证");
        long first = chat.history(applicant, APPROVALS, Long.MAX_VALUE).lines().getFirst().id();
        decide(expense(), manager, "reject", "金额不符");
        chat.read(applicant, APPROVALS, Long.MAX_VALUE);
        assertThat(notices.findById(first).orElseThrow().isRead()).isFalse();
        chat.read(applicant, APPROVALS, first);
        var sync = chat.sync(applicant, APPROVALS, first, true);
        assertThat(sync.batch().lines()).singleElement().satisfies(next -> {
            assertThat(next.result().comment()).isEqualTo("金额不符");
            assertThat(notices.findById(next.id()).orElseThrow().isRead()).isFalse();
        });
        assertThatThrownBy(() -> chat.context(manager, APPROVALS, first)).isInstanceOf(BusinessException.class);
    }

    @Test
    void correctionsAndWithdrawalsDoNotCreateResultsAndStaffCannotPostToThisChannel() {
        decide(expense(), manager, "return", "请补充行程单");
        applications.withdraw(expense(), applicant);
        assertThat(chat.history(applicant, APPROVALS, Long.MAX_VALUE).lines()).isEmpty();
        assertThatThrownBy(() -> chat.send(manager, APPROVALS, "已通过", "manual-result"))
                .isInstanceOf(BusinessException.class);
    }
}
