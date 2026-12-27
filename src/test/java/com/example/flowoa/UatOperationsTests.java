package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.domain.Priority;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class UatOperationsTests {
    @Autowired EmployeeRepository employees;
    @Autowired ApplicationService applications;
    @Autowired ApprovalService approvals;

    private Long submit(String title, Priority priority) {
        var form = new ApplicationForm();
        form.setType(ApplicationType.EXPENSE);
        form.setSubmissionId(UUID.randomUUID());
        form.setPriority(priority);
        form.setTitle("队列验收" + title);
        form.setReason("客户现场验收交通费");
        form.setAmount(BigDecimal.TEN);
        return applications.submit(employees.findByUsername("zhangwei").orElseThrow().getId(), form);
    }

    @Test
    void tc31UrgentFirstThenOldestAndOnlyTheHandlerGetsHistory() {
        var manager = employees.findByUsername("manager").orElseThrow().getId();
        var other = employees.findByUsername("manager2").orElseThrow().getId();
        var before = approvals.pendingCount(manager);
        var handled = approvals.history(manager, 0).getTotalElements();
        var otherHandled = approvals.history(other, 0).getTotalElements();
        var early = submit("普通甲", Priority.NORMAL);
        var later = submit("普通乙", Priority.NORMAL);
        var urgent = submit("加急", Priority.URGENT);
        var queue = approvals.pending(manager, 0, "队列验收").getContent();
        assertThat(queue).extracting(task -> task.getApplication().getId()).containsExactly(urgent, early, later);
        assertThat(approvals.pendingCount(manager)).isEqualTo(before + 3);

        var firstTask = queue.getFirst().getId();
        approvals.decide(firstTask, manager, "approve", "凭证已核对");
        assertThat(approvals.pending(manager, 0, "队列验收").getContent())
                .extracting(task -> task.getApplication().getId()).containsExactly(early, later);
        assertThat(approvals.pendingCount(manager)).isEqualTo(before + 2);
        var history = approvals.history(manager, 0);
        assertThat(history.getTotalElements()).isEqualTo(handled + 1);
        assertThat(history.getContent()).extracting(ApprovalTask::getId).containsOnlyOnce(firstTask);
        assertThat(approvals.history(other, 0).getTotalElements()).isEqualTo(otherHandled);
    }
}
