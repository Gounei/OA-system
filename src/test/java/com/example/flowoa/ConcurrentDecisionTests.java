package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.AuditLog;
import com.example.flowoa.domain.Notification;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.AuditLogRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:decision-races;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
class ConcurrentDecisionTests {
    @Autowired private ApplicationService applications;
    @Autowired private ApprovalService approvals;
    @Autowired private EmployeeRepository employees;
    @Autowired private ApprovalApplicationRepository records;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private NotificationRepository notices;
    @Autowired private AuditLogRepository audit;
    @Autowired private PlatformTransactionManager transactions;

    private Long id, applicant, manager, finance, otherFinance, firstTask, finalTask;

    @BeforeEach
    void submitExpense() {
        applicant = employees.findByUsername("zhangwei").orElseThrow().getId();
        manager = employees.findByUsername("manager").orElseThrow().getId();
        finance = employees.findByUsername("finance").orElseThrow().getId();
        otherFinance = employees.findByUsername("finance2").orElseThrow().getId();
        var form = new ApplicationForm();
        form.setType(ApplicationType.EXPENSE);
        form.setSubmissionId(UUID.randomUUID());
        form.setTitle("出差交通报销");
        form.setReason("客户拜访高铁票");
        form.setAmount(new BigDecimal("282.00"));
        id = applications.submit(applicant, form);
        var chain = tasks.findByApplicationIdOrderByStepOrderAsc(id);
        firstTask = chain.getFirst().getId();
        finalTask = chain.getLast().getId();
    }

    @Test
    void opposingFinanceDecisionsProduceOneResult() throws Exception {
        managerApproves();
        var results = race(false, this::financeApproves,
                () -> approvals.decide(finalTask, otherFinance, "reject", "凭证有误"));
        assertThat(results).containsExactlyInAnyOrder(true, false);
        if (results.getFirst()) {
            assertApproved();
        } else {
            var last = assertClosed(ApplicationStatus.REJECTED, TaskStatus.APPROVED, TaskStatus.REJECTED,
                    "提交申请", "审批通过", "审批驳回").getLast();
            assertThat(last.getApprover().getId()).isEqualTo(otherFinance);
            assertThat(last.getComment()).isEqualTo("凭证有误");
            assertMessages("审批进度更新", "申请被驳回");
        }
    }

    @Test
    void finalApprovalAndWithdrawalProduceOneResult() throws Exception {
        managerApproves();
        var results = race(false, this::financeApproves, this::withdraw);
        assertThat(results).containsExactlyInAnyOrder(true, false);
        if (results.getFirst()) assertApproved();
        else assertWithdrawn(true);
    }

    @ParameterizedTest(name = "TC38 经理先通过 = {0}")
    @ValueSource(booleans = {true, false})
    void managerAndWithdrawalRespectTheCommitOrder(boolean managerFirst) throws Exception {
        if (managerFirst) {
            assertThat(race(true, this::managerApproves, this::withdraw)).containsExactly(true, true);
        } else {
            assertThat(race(true, this::withdraw, this::managerApproves)).containsExactly(true, false);
        }
        assertWithdrawn(managerFirst);
    }

    private void managerApproves() {
        approvals.decide(firstTask, manager, "approve", "行程属实");
    }

    private void financeApproves() {
        approvals.decide(finalTask, finance, "approve", "凭证一致");
    }

    private void withdraw() {
        applications.withdraw(id, applicant);
    }

    private void assertApproved() {
        var last = assertClosed(ApplicationStatus.APPROVED, TaskStatus.APPROVED, TaskStatus.APPROVED,
                "提交申请", "审批通过", "审批通过").getLast();
        assertThat(last.getApprover().getId()).isEqualTo(finance);
        assertThat(last.getComment()).isEqualTo("凭证一致");
        assertMessages("审批进度更新", "申请已通过");
    }

    private void assertWithdrawn(boolean managerApproved) {
        if (managerApproved) {
            assertClosed(ApplicationStatus.WITHDRAWN, TaskStatus.APPROVED, TaskStatus.CANCELLED,
                    "提交申请", "审批通过", "撤回申请");
            assertMessages("审批进度更新");
        } else {
            assertClosed(ApplicationStatus.WITHDRAWN, TaskStatus.CANCELLED, TaskStatus.CANCELLED,
                    "提交申请", "撤回申请");
            assertMessages();
        }
    }

    private List<ApprovalTask> assertClosed(ApplicationStatus status, TaskStatus first, TaskStatus last,
                                             String... expectedActions) {
        // 模拟旧页面重试，拒绝后也不能多写意见、通知或成功日志。
        assertThatThrownBy(this::withdraw).isInstanceOf(BusinessException.class).hasMessageContaining("只有审批中");
        assertThatThrownBy(this::financeApproves).isInstanceOf(BusinessException.class).hasMessageContaining("已处理");
        var record = records.findById(id).orElseThrow();
        assertThat(record.getStatus()).isEqualTo(status);
        assertThat(record.getCompletedAt()).isNotNull();
        var chain = tasks.findByApplicationIdOrderByStepOrderAsc(id);
        assertThat(chain).extracting(ApprovalTask::getStatus).containsExactly(first, last);
        assertThat(chain.getFirst().getComment()).isEqualTo(first == TaskStatus.APPROVED ? "行程属实" : null);
        if (last == TaskStatus.CANCELLED) assertThat(chain.getLast().getComment()).isNull();
        assertThat(notices.approvalReminders(id, null)).isEmpty();
        assertThat(audit.findAll()).filteredOn(log -> "申请".equals(log.getTargetType()) && id.equals(log.getTargetId()))
                .extracting(AuditLog::getAction).containsExactlyInAnyOrder(expectedActions);
        return chain;
    }

    private void assertMessages(String... expected) {
        assertThat(notices.findByLinkAndType("/applications/" + id, NotificationType.APPROVAL))
                .allMatch(n -> n.getRecipient().getId().equals(applicant))
                .extracting(Notification::getTitle)
                .map(title -> title.split("：", 2)[0]).containsExactlyInAnyOrder(expected);
    }

    // TC12 两个事务自由竞争，TC38 让指定事务先锁住同一申请，再同时放行两次业务操作。
    private List<Boolean> race(boolean lockFirst, Runnable first, Runnable second) throws Exception {
        var start = new CyclicBarrier(2);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var a = workers.submit(() -> attempt(start, lockFirst, first));
            var b = workers.submit(() -> attempt(start, false, second));
            return List.of(a.get(12, TimeUnit.SECONDS), b.get(12, TimeUnit.SECONDS));
        } finally {
            workers.shutdownNow();
            assertThat(workers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    private boolean attempt(CyclicBarrier start, boolean lock, Runnable action) {
        try {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                if (lock) records.findByIdForUpdate(id).orElseThrow();
                try {
                    start.await(5, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new AssertionError("并发事务未就绪", failure);
                }
                action.run();
            });
            return true;
        } catch (BusinessException stale) {
            assertThat(stale.getMessage()).containsAnyOf("已处理", "只有审批中的申请可以撤回");
            return false;
        }
    }
}
