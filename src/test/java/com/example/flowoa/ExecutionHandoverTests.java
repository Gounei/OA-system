package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.config.ExecutionIndexMigration;
import com.example.flowoa.domain.*;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.BusinessDetail;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:execution-handover;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "oa.seal-custodians.[财务专用章]=finance,finance2", "oa.seal-custodians.[合同专用章]=admin",
        "oa.seal-custodians.[法人章]=unassigned"
})
@ActiveProfiles("test")
@Transactional
class ExecutionHandoverTests {
    @Autowired EmployeeRepository employees;
    @Autowired ApprovalApplicationRepository applications;
    @Autowired ApprovalTaskRepository tasks;
    @Autowired ApplicationService requests;
    @Autowired ApprovalService approvals;
    @Autowired ExecutionService execution;
    @Autowired ExecutionIndexMigration migration;
    @Autowired EmployeeService people;
    @Autowired TodoService todos;
    @Autowired WorkspaceSearchService search;
    @Autowired EntityManager em;

    private Employee staff(String name) { return employees.findByUsername(name).orElseThrow(); }
    private Long id(String name) { return staff(name).getId(); }
    private ApprovalApplication app(Long key) { return applications.findById(key).orElseThrow(); }

    private ApplicationForm form(String seal) {
        var f = new ApplicationForm();
        f.setSubmissionId(UUID.randomUUID());
        f.setType(seal == null ? ApplicationType.PROCUREMENT : ApplicationType.SEAL);
        f.setTitle(seal == null ? "会议室显示器采购" : seal + "合同续签");
        f.setReason("核对后续交接事项");
        if (seal == null) {
            var line = new BusinessDetail.Line();
            line.setItem("显示器");
            line.setQuantity("2");
            line.setPrice("350");
            f.getDetails().getLines().add(line);
        } else {
            f.getDetails().setCategory(seal);
            f.getDetails().setDocument("V1");
            f.getDetails().setCopies("2");
        }
        return f;
    }

    private void approve(Long key, String... users) {
        for (var actor : users) {
            var task = tasks.findByApplicationIdOrderByStepOrderAsc(key).stream()
                    .filter(t -> t.getStatus() == TaskStatus.PENDING).findFirst().orElseThrow();
            approvals.decide(task.getId(), id(actor), "approve", "同意");
        }
    }

    private List<Long> queue(String name, String kind) {
        return todos.inbox(new OaUserDetails(staff(name)), kind, 0).items().stream()
                .filter(i -> i.kind().equals(kind)).map(TodoService.Item::id).toList();
    }

    @Test
    @WithUserDetails("admin")
    void partialReceiptMovesOnlyTheBalanceAndKeepsTheOriginalApplicant(@Autowired WebApplicationContext context)
            throws Exception {
        var original = id("zhangwei");
        var next = id("lina");
        var key = requests.submit(original, form(null));
        approve(key, "manager", "finance", "admin");
        execution.register(original, key, 0, 1, "A1", null);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var html = mvc.perform(get("/employees/" + original + "/toggle")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("采购单的收货职责", "successorId").doesNotContain(app(key).getTitle());
        people.toggleEnabled(original, id("admin"), true, "cancel", next);
        em.flush();
        em.clear();
        assertThat(app(key).getApplicant().getId()).isEqualTo(original);
        assertThat(app(key).getApplicantName()).isEqualTo(staff("zhangwei").getFullName());
        assertThat(queue("lina", "receipt")).containsOnlyOnce(key);
        assertThat(requests.detail(key, next).isCanReadFiles()).isFalse();
        assertThat(execution.ledger(next, false, 0)).extracting(ApprovalApplication::getId).contains(key);
        assertThat(search.search(new OaUserDetails(staff("lina")), app(key).getApplicationNo(), "applications", 0)
                .total()).isOne();
        people.toggleEnabled(original, id("admin"));
        assertThat(queue("zhangwei", "receipt")).doesNotContain(key);
        execution.register(next, key, 0, 1, "A1", null);
        assertThat(execution.progress(app(key), staff("lina")).items().getFirst().remaining()).isOne();
        execution.register(next, key, 0, 1, "A2", null);
        var progress = execution.progress(app(key), staff("lina"));
        assertThat(progress.records()).extracting(ExecutionEntry::getActorId).containsExactly(next, original);
        assertThat(progress.state()).isEqualTo("全部到货");
        assertThat(queue("lina", "receipt")).doesNotContain(key);
        assertThat(people.handoverPreview(next, id("admin")).execution().receipts()).isZero();
        assertThatThrownBy(() -> execution.register(original, key, 0, 1, "A3", null)).hasMessageContaining("无权");
    }

    @Test
    void inFlightPurchaseCanMoveTwiceBeforeApproval() {
        var key = requests.submit(id("zhangwei"), form(null));
        people.toggleEnabled(id("zhangwei"), id("admin"), true, null, id("lina"));
        people.toggleEnabled(id("lina"), id("admin"), true, null, id("wangfang"));
        assertThat(queue("wangfang", "receipt")).doesNotContain(key);
        approve(key, "manager", "finance", "admin");
        assertThat(queue("wangfang", "receipt")).containsOnlyOnce(key);
        assertThat(execution.progress(app(key), staff("wangfang")).authorized()).isTrue();
    }

    @Test
    void noSuccessorCannotOrphanLegacyPurchases() {
        var key = requests.submit(id("zhangwei"), form(null));
        approve(key, "manager", "finance", "admin");
        app(key).setExecutionOwnerId(null);
        assertThat(people.handoverPreview(id("zhangwei"), id("admin")).execution().receipts()).isOne();
        assertThatThrownBy(() -> people.toggleEnabled(id("zhangwei"), id("admin")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("采购");
        assertThat(staff("zhangwei").isEnabled()).isTrue();
        assertThat(queue("zhangwei", "receipt")).contains(key);
    }

    @Test
    void partialSealMovesToAuthorizedBackupRatherThanTheCalendarSuccessor() {
        var key = requests.submit(id("zhangwei"), form("公章"));
        approve(key, "manager", "admin2");
        execution.register(id("admin"), key, 0, 1, "C1", "V1");
        var preview = people.handoverPreview(id("admin"), id("admin2")).execution();
        assertThat(preview.seals()).isOne();
        assertThat(preview.blockedSeals()).isZero();
        people.toggleEnabled(id("admin"), id("admin2"), true, "cancel", id("lina"));
        assertThat(queue("admin2", "seal")).containsOnlyOnce(key);
        assertThat(queue("lina", "seal")).doesNotContain(key);
        assertThat(requests.detail(key, id("admin2")).isCanReadFiles()).isTrue();
        people.toggleEnabled(id("admin"), id("admin2"));
        migration.run(null);
        assertThat(queue("admin", "seal")).doesNotContain(key);
        execution.register(id("admin2"), key, 0, 1, "C2", "V1");
        assertThat(queue("admin2", "seal")).doesNotContain(key);
        assertThat(execution.progress(app(key), staff("admin2")).state()).isEqualTo("已用印");
    }

    @Test
    void singleKeeperBlocksDeactivationUntilPendingSealIsHandled() {
        var key = requests.submit(id("zhangwei"), form("合同专用章"));
        assertThat(people.handoverPreview(id("admin"), id("admin2")).execution().blockedSeals()).isOne();
        assertThatThrownBy(() -> people.toggleEnabled(id("admin"), id("admin2")))
                .hasMessageContaining("其他在职保管人");
        assertThat(staff("admin").isEnabled()).isTrue();
        assertThat(app(key).getStatus()).isEqualTo(ApplicationStatus.PENDING);
    }

    @Test
    void noMatchingKeeperStopsSubmission() {
        assertThatThrownBy(() -> requests.submit(id("zhangwei"), form("法人章"))).hasMessageContaining("保管人");
    }

    @Test
    void keeperCannotHandleOwnRequestAndOverrideTakesPrecedence() {
        var own = requests.submit(id("admin"), form("公章"));
        assertThat(app(own).getExecutionOwnerId()).isEqualTo(id("admin2"));
        var key = requests.submit(id("zhangwei"), form("财务专用章"));
        assertThat(app(key).getExecutionOwnerId()).isEqualTo(id("finance"));
        people.toggleEnabled(id("finance"), id("admin"), true, null, null);
        approve(key, "manager", "admin2");
        assertThat(queue("finance2", "seal")).contains(key);
        assertThat(execution.progress(app(key), staff("admin")).authorized()).isFalse();
        assertThat(execution.ledger(id("admin"), true, 0)).extracting(ApprovalApplication::getId).doesNotContain(key);
    }

    @Test
    void finalApprovalChecksCurrentAvailabilityEvenIfAnAccountChangedOutsideTheHandover() {
        var key = requests.submit(id("zhangwei"), form("合同专用章"));
        approve(key, "manager");
        staff("admin").setEnabled(false);
        em.flush();
        em.clear();
        assertThatThrownBy(() -> approve(key, "admin2")).hasMessageContaining("保管人");
    }
}
