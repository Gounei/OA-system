package com.example.flowoa;

import static com.example.flowoa.domain.ApplicationType.PROCUREMENT;
import static com.example.flowoa.domain.ApplicationType.SEAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.config.ExecutionIndexMigration;
import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.Priority;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.ExecutionService;
import com.example.flowoa.service.TodoService;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ExecutionIndexMigrationTests {
    private static final String ORDER = """
            {"lines":[{"item":"显示器","quantity":"3"},{"item":"支架","quantity":"1"}]}
            """;
    private static final String STAMP = """
            {"category":"合同章","document":"V1","copies":"2"}
            """;

    @Autowired private ExecutionIndexMigration migration;
    @Autowired private ApprovalApplicationRepository applications;
    @Autowired private EmployeeRepository employees;
    @Autowired private ExecutionService execution;
    @Autowired private ApplicationService requests;
    @Autowired private ApprovalService approvals;
    @Autowired private TodoService todos;
    @Autowired private EntityManager em;

    private OaUserDetails user(String login) {
        return new OaUserDetails(employees.findByUsername(login).orElseThrow());
    }

    private Long legacy(ApplicationType type, String data) {
        var app = new ApprovalApplication();
        app.setApplicant(employees.findByUsername("zhangwei").orElseThrow());
        app.setApplicationNo("IDX-" + UUID.randomUUID().toString().substring(0, 16));
        app.setTitle("历史" + type.getLabel());
        app.setReason("核对办理待办");
        app.setType(type);
        if (type.requiresAmount()) app.setAmount(BigDecimal.TEN);
        app.setStatus(ApplicationStatus.APPROVED);
        app.setPriority(Priority.NORMAL);
        app.setTotalSteps(1);
        app.setCompletedAt(LocalDateTime.now());
        app.setBusinessData(data);
        return applications.save(app).getId();
    }

    private Boolean indexed(Long id) {
        return em.createQuery("select a.executionOpen from ApprovalApplication a where a.id = :id", Boolean.class)
                .setParameter("id", id).getSingleResult();
    }

    private List<Long> queue(OaUserDetails actor, String kind) {
        return todos.inbox(actor, kind, 0).items().stream().filter(item -> item.kind().equals(kind))
                .map(TodoService.Item::id).toList();
    }

    @Test
    void upgradeResumesAfterOneHundredAndSkipsExistingOrIneligibleRows() {
        var owner = user("zhangwei");
        var admin = user("admin");
        var before = todos.summary(owner).receipt();
        var stamps = todos.summary(admin).seal();
        var done = legacy(PROCUREMENT, ORDER);
        applications.findById(done).orElseThrow().setExecutionOpen(false);
        var pending = legacy(PROCUREMENT, ORDER);
        applications.findById(pending).orElseThrow().setStatus(ApplicationStatus.PENDING);
        var expense = legacy(ApplicationType.EXPENSE, "{}");
        for (int i = 0; i < 101; i++) legacy(PROCUREMENT, null);
        var order = legacy(PROCUREMENT, ORDER);
        var seal = legacy(SEAL, STAMP);
        migration.run(null);
        assertThat(applications.unindexedExecutions(PageRequest.of(0, 1))).isEmpty();
        assertThat(indexed(pending)).isNull();
        assertThat(indexed(expense)).isNull();
        assertThat(indexed(done)).isFalse();
        assertThat(todos.summary(owner).receipt()).isEqualTo(before + 1);
        assertThat(todos.summary(admin).seal()).isEqualTo(stamps + 1);
        assertThat(queue(owner, "receipt")).contains(order).doesNotContain(pending, done);
        assertThat(queue(admin, "seal")).contains(seal);
        assertThat(queue(owner, "seal")).doesNotContain(seal);
        assertThat(queue(admin, "receipt")).doesNotContain(order);
        migration.run(null);
        assertThat(indexed(done)).isFalse();
        assertThat(todos.summary(owner).receipt()).isEqualTo(before + 1);
        assertThat(todos.summary(admin).seal()).isEqualTo(stamps + 1);
    }

    @Test
    void backfillUsesEachLinesActualQuantitiesAndKeepsLiveUpdatesConsistent() {
        var owner = user("zhangwei");
        var admin = user("admin");
        var partialOrder = legacy(PROCUREMENT, ORDER);
        var fullOrder = legacy(PROCUREMENT, ORDER);
        var partialSeal = legacy(SEAL, STAMP);
        var fullSeal = legacy(SEAL, STAMP);
        execution.register(owner.getId(), partialOrder, 0, 3, "A1", null);
        execution.register(owner.getId(), fullOrder, 0, 3, "B1", null);
        execution.register(owner.getId(), fullOrder, 1, 1, "B2", null);
        execution.register(admin.getId(), partialSeal, 0, 1, "C1", "V1");
        execution.register(admin.getId(), fullSeal, 0, 2, "D1", "V1");
        // 旧版本已有登记记录，但尚无 execution_open 标记。只清除此用例创建的四行。
        em.flush();
        em.createQuery("update ApprovalApplication a set a.executionOpen = null where a.id in :ids")
                .setParameter("ids", List.of(partialOrder, fullOrder, partialSeal, fullSeal)).executeUpdate();
        em.clear();
        migration.run(null);
        assertThat(queue(owner, "receipt")).contains(partialOrder).doesNotContain(fullOrder);
        assertThat(queue(admin, "seal")).contains(partialSeal).doesNotContain(fullSeal);
        execution.register(owner.getId(), partialOrder, 1, 1, "A2", null);
        execution.register(admin.getId(), partialSeal, 0, 1, "C2", "V1");
        migration.run(null);
        assertThat(queue(owner, "receipt")).doesNotContain(partialOrder, fullOrder);
        assertThat(queue(admin, "seal")).doesNotContain(partialSeal, fullSeal);
        for (var id : List.of(partialOrder, fullOrder, partialSeal, fullSeal)) {
            assertThat(indexed(id)).isFalse();
        }
    }

    @Test
    @WithUserDetails("zhangwei")
    void malformedHistoricDataDoesNotPreventValidDocumentsFromBeingIndexed(
            @Autowired WebApplicationContext context) throws Exception {
        var missing = List.of(legacy(PROCUREMENT, null), legacy(PROCUREMENT, "{"), legacy(PROCUREMENT, "null"),
                legacy(PROCUREMENT, "{\"lines\":[null]}"), legacy(PROCUREMENT, "{\"lines\":[{}]}"),
                legacy(SEAL, "{}"), legacy(SEAL, STAMP.replace("\"2\"", "\"?\"")));
        var order = legacy(PROCUREMENT, ORDER);
        migration.run(null);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (Long id : missing) {
            assertThat(indexed(id)).isFalse();
            var page = mvc.perform(get("/applications/" + id)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(page).contains("缺少办理明细", "审批进度").doesNotContain("id=\"execution\"");
        }
        assertThat(indexed(order)).isTrue();
    }

    @Test
    void invalidQuantitiesAndExcessHistoricalRegistrationsDoNotCreateImpossibleTodos() {
        var owner = user("zhangwei");
        var negative = legacy(PROCUREMENT, ORDER.replace("3", "-2"));
        var tooMany = legacy(SEAL, STAMP.replace("2", "100000"));
        var excess = legacy(PROCUREMENT, ORDER);
        execution.register(owner.getId(), excess, 0, 3, "H1", null);
        // 模拟早期系统的异常总量，首项已收 3 件，但纸质审批单仅批 2 件。
        em.createQuery("update ApprovalApplication a set a.executionOpen = null, a.businessData = :data where a.id = :id")
                .setParameter("id", excess).setParameter("data", ORDER.replace("3", "2")).executeUpdate();
        em.clear();
        migration.run(null);
        for (Long id : List.of(negative, tooMany, excess)) {
            assertThat(indexed(id)).isFalse();
            assertThat(execution.progress(applications.findById(id).orElseThrow(),
                    employees.findById(owner.getId()).orElseThrow())).isNull();
        }
    }

    @Test
    void approvingAnOlderFormWithoutLinesOrStampDetailsDoesNotOpenAnExecution() {
        for (var type : List.of(PROCUREMENT, SEAL)) {
            var form = new ApplicationForm();
            form.setSubmissionId(UUID.randomUUID());
            form.setType(type);
            form.setTitle("历史单据" + type.getLabel());
            form.setReason("已在原系统提交，无办理明细");
            if (type.requiresAmount()) form.setAmount(BigDecimal.TEN);
            var owner = user("zhangwei");
            var id = requests.submit(owner.getId(), form);
            var actors = type == PROCUREMENT ? List.of("manager", "finance", "admin") : List.of("manager", "admin2");
            for (String name : actors) {
                var actor = user(name);
                var task = requests.detail(id, actor.getId()).getActionableTaskId();
                approvals.decide(task, actor.getId(), "approve", "");
            }
            assertThat(applications.findById(id).orElseThrow().getStatus()).isEqualTo(ApplicationStatus.APPROVED);
            assertThat(indexed(id)).isFalse();
        }
    }
}
