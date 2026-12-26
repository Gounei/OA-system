package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.WorkflowService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:joint-test;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
class ConcurrentVoteTests {
    @Autowired private WorkflowService workflows;
    @Autowired private EmployeeRepository employees;
    @Autowired private ApplicationService service;
    @Autowired private ApprovalService approvals;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private NotificationRepository notices;

    @Test
    void simultaneousLastVotesOnlyStartOneNextStage() throws Exception {
        var flow = workflows.toForm(ApplicationType.EXPENSE);
        flow.setStepsText("财务会签|FINANCE|ALL|BOTH\n业务确认|MANAGER");
        workflows.update(ApplicationType.EXPENSE, flow, employees.findByUsername("admin").orElseThrow().getId());
        var form = new ApplicationForm();
        form.setType(ApplicationType.EXPENSE);
        form.setSubmissionId(UUID.randomUUID());
        form.setTitle("团队差旅报销");
        form.setReason("华东地区销售拜访");
        form.setAmount(new BigDecimal("200.00"));
        var id = service.submit(employees.findByUsername("zhangwei").orElseThrow().getId(), form);
        var votes = tasks.findByApplicationIdAndStepOrderOrderById(id, 1);
        assertThat(votes).hasSize(2);
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var futures = votes.stream().map(v -> workers.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return approvals.decide(v.getId(), v.getApprover().getId(), "approve", "").isWaitingForOthers();
            })).toList();
            assertThat(List.of(futures.get(0).get(10, TimeUnit.SECONDS), futures.get(1).get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(tasks.findByApplicationIdAndStepOrderOrderById(id, 1))
                .allMatch(t -> t.getStatus() == TaskStatus.APPROVED);
        assertThat(tasks.findByApplicationIdAndStepOrderOrderById(id, 2)).hasSize(1)
                .allMatch(t -> t.getStatus() == TaskStatus.PENDING);
        assertThat(notices.findByLinkAndType("/applications/" + id, NotificationType.TODO)).hasSize(1);
    }
}
