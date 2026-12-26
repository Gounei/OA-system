package com.example.flowoa;

import static org.assertj.core.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.*;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.BusinessDetail;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.*;
import com.example.flowoa.service.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class WorkspaceTests {
    @Autowired private RequestDocuments documents;
    @Autowired private RequestRules rules;
    @Autowired private ApplicationService service;
    @Autowired private ApprovalService approvals;
    @Autowired private ApprovalApplicationRepository applications;
    @Autowired private ApplicationFileRepository files;
    @Autowired private EmployeeRepository employees;
    @Autowired private PaymentService payments;
    @Autowired private ExecutionService execution;
    @Autowired private ScheduleService calendar;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private NotificationService notifications;

    private Long user(String name) {
        return employees.findByUsername(name).orElseThrow().getId();
    }

    private ApplicationForm bill(String invoice) {
        var form = new ApplicationForm();
        form.setType(ApplicationType.EXPENSE);
        form.setSubmissionId(UUID.randomUUID());
        form.setTitle("出差报销");
        form.setReason("本次报销往返路费");
        var line = new BusinessDetail.Line();
        line.setItem("往返高铁");
        line.setInvoice(invoice);
        line.setPrice("350.19");
        form.getDetails().getLines().add(line);
        return form;
    }

    private Long current(Long id) {
        return tasks.findByApplicationIdOrderByStepOrderAsc(id).stream()
                .filter(t -> t.getStatus() == TaskStatus.PENDING).findFirst().orElseThrow().getId();
    }

    private void accept(Long id, String name) {
        approvals.decide(current(id), user(name), "approve", null);
    }

    @Test
    void incompleteDraftStaysPrivateAndCannotBeUpdatedFromStaleWindow() {
        var owner = user("zhangwei");
        var form = bill("HZ101");
        form.setReason("");
        documents.save(owner, form);
        assertThat(documents.list(owner, 0)).hasSize(1);
        assertThatThrownBy(() -> documents.resume(user("admin"), form.getSubmissionId()))
                .isInstanceOf(BusinessException.class);
        var edit = documents.resume(owner, form.getSubmissionId());
        edit.setTitle("新标题");
        documents.save(owner, edit);
        assertThatThrownBy(() -> documents.save(owner, form)).hasMessageContaining("其他窗口");
    }

    @Test
    void publishingDraftPreservesOnlyKeptFilesAndRetryDoesNotDuplicate() {
        var owner = user("zhangwei");
        var form = bill("HZ102");
        form.setFiles(List.of(new MockMultipartFile("files", "A.pdf", "application/pdf", "%PDF-1.4".getBytes()),
                new MockMultipartFile("files", "B.pdf", "application/pdf", "%PDF-1.6".getBytes())));
        documents.save(owner, form);
        var edit = documents.resume(owner, form.getSubmissionId());
        edit.setRemoved(List.of(documents.draftFiles(owner, form.getSubmissionId()).get(0).getId()));
        Long id = service.submit(owner, edit);
        assertThat(service.submit(owner, edit)).isEqualTo(id);
        assertThat(documents.list(owner, 0)).isEmpty();
        assertThat(files.findAllByApplicationIdOrderById(id)).extracting(ApplicationFileRepository.Info::getFilename)
                .containsExactly("B.pdf");
        assertThat(service.detail(id, user("admin")).isCanReadFiles()).isFalse();
        assertThat(service.detail(id, user("manager")).isCanReadFiles()).isFalse();
        assertThatThrownBy(() -> documents.save(owner, form)).hasMessageContaining("已经提交");
    }

    @Test
    void invalidFileIsRejectedBeforeSubmission() {
        var form = bill("HZ103");
        form.setFiles(List.of(new MockMultipartFile("files", "A.pdf", "application/pdf", "ordinary text".getBytes())));
        assertThatThrownBy(() -> service.submit(user("zhangwei"), form)).hasMessageContaining("扩展名");
    }

    @Test
    void approvedOrPendingInvoiceIsReservedAcrossOwners() {
        var first = service.submit(user("zhangwei"), bill("ab-1234"));
        accept(first, "manager");
        accept(first, "finance");
        assertThatThrownBy(() -> service.submit(user("lina"), bill("AB-1234"))).hasMessageContaining("票号");
    }

    @Test
    void amountRecalculatedAndMismatchRejected() {
        var form = bill(null);
        form.setType(ApplicationType.PROCUREMENT);
        form.getDetails().getLines().get(0).setQuantity("3");
        var owner = user("zhangwei");
        Long id = service.submit(owner, form);
        assertThat(applications.findById(id).orElseThrow().getAmount()).isEqualByComparingTo("1050.57");
        form.setAmount(BigDecimal.TEN);
        assertThatThrownBy(() -> service.submit(owner, form)).hasMessageContaining("不一致");
    }

    @Test
    void correctionClosesOldTasksAndKeepsOriginalWhileRestartingAtFirstStep() {
        var owner = user("zhangwei");
        Long old = service.submit(owner, bill("HZ104"));
        accept(old, "manager");
        var active = tasks.findById(current(old)).orElseThrow();
        assertThat(active.getActivatedAt()).isNotNull();
        approvals.decide(active.getId(), user("finance"), "return", "请附发票");
        assertThat(applications.findById(old).orElseThrow().getStatus()).isEqualTo(ApplicationStatus.RETURNED);
        var copy = rules.revise(old, owner);
        copy.setTitle("补正后的报销");
        var next = service.submit(owner, copy);
        assertThat(applications.findByPreviousId(old).orElseThrow().getId()).isEqualTo(next);
        assertThat(service.detail(old, owner).getRejectedTask().getComment()).isEqualTo("请附发票");
        assertThat(service.detail(next, user("manager")).getActionableTaskId()).isNotNull();
        assertThatThrownBy(() -> rules.revise(old, owner)).hasMessageContaining("已有新版本");
        assertThatThrownBy(() -> rules.revise(old, user("admin"))).hasMessageContaining("不能重新提交");
    }

    @Test
    void returnRequiresReason() {
        var id = service.submit(user("zhangwei"), bill(null));
        assertThatThrownBy(() -> approvals.decide(current(id), user("manager"), "return", " "))
                .hasMessageContaining("补正");
    }

    @Test
    void reminderIsRateLimitedAndWithdrawalReleasesTicket() {
        var owner = user("zhangwei");
        var id = service.submit(owner, bill("HZ105"));
        var task = current(id);
        service.remind(id, owner, task);
        assertThatThrownBy(() -> service.remind(id, owner, task)).hasMessageContaining("30 分钟");
        service.withdraw(id, owner);
        assertThat(service.submit(owner, bill("HZ105"))).isNotEqualTo(id);
    }

    @Test
    void staleReminderCannotReachNextHandler() {
        var owner = user("zhangwei");
        var id = service.submit(owner, bill(null));
        var task = current(id);
        accept(id, "manager");
        assertThatThrownBy(() -> service.remind(id, owner, task)).hasMessageContaining("节点已变更");
    }

    @Test
    void approvedTripIsLinkedOnlyByOwnerAndCalendarIsScoped() {
        var owner = user("zhangwei");
        var trip = bill(null);
        var day = LocalDate.of(2034, 2, 1);
        trip.setType(ApplicationType.TRIP);
        trip.getDetails().setEstimate("250.19");
        trip.setStartDate(day.minusDays(1));
        trip.setEndDate(day);
        var id = service.submit(owner, trip);
        accept(id, "manager");
        accept(id, "hr");
        var expense = bill("HZ106");
        expense.setTripId(id);
        var expenseId = service.submit(owner, expense);
        var summary = execution.tripSummary(applications.findById(expenseId).orElseThrow());
        assertThat(summary.over()).isEqualByComparingTo("100.00");
        assertThat(summary.paid()).isEqualByComparingTo("0.00");
        assertThat(applications.findByTripIdOrderByCreatedAtDesc(id)).extracting(ApprovalApplication::getId)
                .containsExactly(expenseId);
        assertThat(calendar.days(owner, day, 2).getFirst().events()).hasSize(1);
        assertThat(calendar.days(owner, day, 2).getLast().events()).isEmpty();
        assertThat(calendar.days(user("admin"), day, 1).getFirst().events()).isEmpty();
        assertThatThrownBy(() -> service.submit(user("lina"), expense)).hasMessageContaining("本人已通过");
    }

    @Test
    void registrationIsFinalAndIdempotent() {
        var finance = user("finance");
        var owner = user("zhangwei");
        var id = service.submit(owner, bill("HZ107"));
        accept(id, "manager");
        accept(id, "finance");
        var before = notifications.unreadCount(owner);
        payments.register(finance, id, "PAY-A100");
        payments.register(finance, id, "pay-a100");
        assertThat(notifications.unreadCount(owner)).isEqualTo(before + 1);
        assertThat(payments.list(finance, true, "A100", 0)).hasSize(1);
        assertThatThrownBy(() -> payments.register(finance, id, "PAY-A101")).hasMessageContaining("已有付款回执");
    }

    @Test
    void approvalMustPrecedePaymentAndOnlyFinanceCanRegister() {
        var id = service.submit(user("zhangwei"), bill(null));
        assertThatThrownBy(() -> payments.register(user("admin"), id, "A123")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> payments.register(user("finance"), id, "A123")).hasMessageContaining("已通过");
    }

    @Test
    void originalEvidenceIsLimitedToOwnerAndActiveVerifier() {
        var owner = user("zhangwei");
        var id = service.submit(owner, bill("HZ108"));
        assertThat(service.detail(id, owner).isCanReadFiles()).isTrue();
        assertThat(service.detail(id, user("manager")).isCanReadFiles()).isFalse();
        accept(id, "manager");
        assertThat(service.detail(id, user("finance2")).isCanReadFiles()).isTrue();
        accept(id, "finance");
        assertThatThrownBy(() -> service.detail(id, user("finance2"))).isInstanceOf(BusinessException.class);
        assertThat(service.detail(id, user("finance")).isCanReadFiles()).isFalse();
        assertThat(service.detail(id, user("hr")).isCanReadFiles()).isFalse();
    }

    @Test
    void deliveriesAreBoundToApprovedLinesAndDoNotDoubleCount() {
        var owner = user("zhangwei");
        var form = bill(null);
        form.setType(ApplicationType.PROCUREMENT);
        var chair = form.getDetails().getLines().getFirst();
        chair.setQuantity("4");
        chair.setItem("座椅");
        chair.setPrice("320");
        var display = new BusinessDetail.Line();
        display.setQuantity("2");
        display.setItem("显示器");
        display.setPrice("1100");
        form.getDetails().getLines().add(display);
        var id = service.submit(owner, form);
        for (String actor : List.of("manager", "finance", "admin")) accept(id, actor);
        execution.register(owner, id, 0, 4, "R-01", null);
        execution.register(owner, id, 0, 4, "R-01", null);
        var app = applications.findById(id).orElseThrow();
        assertThat(app.getAmount()).isEqualByComparingTo("3480");
        assertThat(app.getStatus()).isEqualTo(ApplicationStatus.APPROVED);
        var progress = execution.progress(app, employees.findById(owner).orElseThrow());
        assertThat(progress.records()).hasSize(1);
        assertThat(progress.state()).isEqualTo("部分到货");
        assertThat(progress.items().get(1).remaining()).isEqualTo(2);
        assertThatThrownBy(() -> execution.register(owner, id, 0, 1, "R-02", null)).hasMessageContaining("超过");
    }

    @Test
    void sealCustodyIsSeparateFromAdminAndVersionAndQuantityAreEnforced() {
        var form = bill(null);
        form.setType(ApplicationType.SEAL);
        form.getDetails().setCopies("3");
        form.getDetails().setCategory("公章");
        form.getDetails().setDocument("V1");
        var id = service.submit(user("zhangwei"), form);
        accept(id, "manager");
        accept(id, "admin2");
        assertThatThrownBy(() -> execution.register(user("admin2"), id, 0, 2, "A", "V1"))
                .hasMessageContaining("无权");
        execution.register(user("admin"), id, 0, 2, "A", "V1");
        assertThatThrownBy(() -> execution.register(user("admin"), id, 0, 2, "B", "V1"))
                .hasMessageContaining("超过");
        assertThatThrownBy(() -> execution.register(user("admin"), id, 0, 1, "B", "V2"))
                .hasMessageContaining("版本");
        var progress = execution.progress(applications.findById(id).orElseThrow(),
                employees.findByUsername("admin").orElseThrow());
        assertThat(progress.items().getFirst().remaining()).isOne();
    }
}
