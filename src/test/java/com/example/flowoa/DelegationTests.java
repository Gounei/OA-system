package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.*;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.*;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:delegations;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@Transactional
class DelegationTests {
    @Autowired private DelegationService delegations;
    @Autowired private DelegationRepository rules;
    @Autowired private EmployeeRepository people;
    @Autowired private EmployeeService employees;
    @Autowired private DepartmentService departments;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private ApplicationService applications;
    @Autowired private ApprovalService approvals;
    @Autowired private WorkflowService workflows;
    @Autowired private AuditService audit;

    private Employee person(String name) {
        return people.findByUsername(name).orElseThrow();
    }

    private Long id(String name) {
        return person(name).getId();
    }

    private String pair(String employee) {
        var department = person(employee).getDepartment();
        return department.getId() + "/" + department.getManager().getId() + "/" + department.getDelegate().getId();
    }

    private Long schedule() {
        var now = LocalDateTime.now();
        return delegations.create(id("hr"), pair("zhangwei"), now.minusMinutes(5), now.plusDays(1), "出差");
    }

    private ApprovalTask submit(String name) {
        var form = new ApplicationForm();
        form.setSubmissionId(UUID.randomUUID());
        form.setType(ApplicationType.EXPENSE);
        form.setTitle("外出调研餐费报销");
        form.setReason("本地交通及工作餐");
        form.setAmount(BigDecimal.TEN);
        var app = applications.submit(id(name), form);
        return tasks.findByApplicationIdOrderByStepOrderAsc(app).getFirst();
    }

    @Test
    void activationAndRevocationAffectOnlyNewAssignmentsEvenWhenReminded() {
        var before = submit("zhangwei");
        var rule = schedule();
        applications.remind(before.getApplication().getId(), id("zhangwei"), before.getId());
        assertThat(before.getApprover().getId()).isEqualTo(id("manager"));
        var trial = workflows.trial(ApplicationType.EXPENSE, workflows.toForm(ApplicationType.EXPENSE), id("zhangwei"), "10");
        assertThat(trial.nodes().getFirst()).contains(person("manager2").getFullName());
        var during = submit("zhangwei");
        assertThat(during.getApprover().getId()).isEqualTo(id("manager2"));
        assertThatThrownBy(() -> approvals.decide(during.getId(), id("manager"), "approve", ""))
                .isInstanceOf(BusinessException.class);
        delegations.revoke(id("admin"), rule);
        applications.remind(during.getApplication().getId(), id("zhangwei"), during.getId());
        assertThat(during.getApprover().getId()).isEqualTo(id("manager2"));
        approvals.decide(during.getId(), id("manager2"), "approve", "");
        assertThat(submit("zhangwei").getApprover().getId()).isEqualTo(id("manager"));
        assertThat(rules.findById(rule).orElseThrow().status(LocalDateTime.now())).isEqualTo("已撤销");
        assertThat(audit.search("技术部", "设置审批代理", 0)).hasSize(1);
        assertThat(audit.search("技术部", "撤销审批代理", 0)).hasSize(1);
    }

    @Test
    void adjacentWindowsAreAllowedButOverlapInvalidTimesAndForgedPairsAreRejected() {
        var now = LocalDateTime.now().withNano(0);
        var start = now.plusHours(1);
        var end = start.plusHours(1);
        var actor = id("admin");
        var key = pair("zhangwei");
        var tech = person("zhangwei").getDepartment();
        delegations.create(actor, key, start, end, "");
        delegations.create(actor, key, end, end.plusDays(1), "");
        assertThat(rules.active(tech.getId(), id("manager"), id("manager2"), start)).isTrue();
        assertThat(rules.active(tech.getId(), id("manager"), id("manager2"), end.plusDays(1))).isFalse();
        assertThat(submit("zhangwei").getApprover().getId()).isEqualTo(id("manager"));
        assertThatThrownBy(() -> delegations.create(actor, key, now, end, "")).hasMessageContaining("已有");
        assertThatThrownBy(() -> delegations.create(actor, key, now, now, "")).hasMessageContaining("起止");
        assertThatThrownBy(() -> delegations.create(actor, key, now.minusDays(2), now.minusDays(1), ""))
                .hasMessageContaining("当前时间");
        assertThatThrownBy(() -> delegations.create(actor, key + "1", now, end, "")).hasMessageContaining("不可用");
        assertThatThrownBy(() -> delegations.create(id("manager"), key, now, end, ""))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void swappingPeopleAndRestoringTheOriginalPairDoesNotRestoreAnOldRule() {
        var stale = pair("zhangwei");
        Long id = schedule();
        var dept = person("zhangwei").getDepartment();
        var original = departments.toForm(dept);
        var changed = departments.toForm(dept);
        changed.setManagerId(id("manager2"));
        changed.setDelegateId(id("manager"));
        departments.update(dept.getId(), changed, id("admin"));
        assertThat(rules.findById(id).orElseThrow().status(LocalDateTime.now())).isEqualTo("已失效");
        assertThatThrownBy(() -> delegations.create(id("hr"), stale, LocalDateTime.now(),
                LocalDateTime.now().plusHours(2), "")).hasMessageContaining("已变更");
        assertThatThrownBy(() -> departments.update(dept.getId(), original, id("admin")))
                .hasMessageContaining("已更新");
        // 管理员刷新后再切回相同的负责人组合，原授权仍须保持失效。
        original.setRevision(dept.getRevision());
        departments.update(dept.getId(), original, id("admin"));
        assertThat(submit("zhangwei").getApprover().getId()).isEqualTo(id("manager"));
    }

    @Test
    void disablingAnAccountInvalidatesItsRuleAndKeepsOrdinaryFallback() {
        var rule = schedule();
        employees.toggleEnabled(id("manager2"), id("admin"));
        assertThat(submit("zhangwei").getApprover().getId()).isEqualTo(id("manager"));
        employees.toggleEnabled(id("manager2"), id("admin"));
        assertThat(rules.findById(rule).orElseThrow().status(LocalDateTime.now())).isEqualTo("已失效");
        employees.toggleEnabled(id("manager"), id("admin"));
        assertThat(submit("zhangwei").getApprover().getId()).isEqualTo(id("manager2"));
    }

    @Test
    void selfApprovalAndRepeatedManagerApprovalRemainExcluded() {
        var now = LocalDateTime.now();
        delegations.create(id("admin"), pair("lina"), now, now.plusDays(1), "");
        assertThat(submit("manager2").getApprover().getId()).isEqualTo(id("manager"));
        schedule();
        var flow = workflows.toForm(ApplicationType.EXPENSE);
        flow.setStepsText("初审|MANAGER\n复审|MANAGER");
        workflows.update(ApplicationType.EXPENSE, flow, id("admin"));
        var first = submit("zhangwei");
        approvals.decide(first.getId(), id("manager2"), "approve", "");
        var second = tasks.findByApplicationIdOrderByStepOrderAsc(first.getApplication().getId()).getLast();
        assertThat(second.getApprover().getId()).isEqualTo(id("manager"));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void simultaneousRequestsCanReserveTheSameWindowOnlyOnce() throws Exception {
        var key = pair("wangfang");
        var start = LocalDateTime.now().plusYears(1);
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var writes = List.of("admin", "hr").stream().map(name -> pool.submit(() -> {
                var actor = id(name);
                gate.await(5, TimeUnit.SECONDS);
                try {
                    delegations.create(actor, key, start, start.plusDays(1), "");
                    return "已保存";
                } catch (BusinessException conflict) {
                    return conflict.getMessage();
                }
            })).toList();
            assertThat(List.of(writes.getFirst().get(10, TimeUnit.SECONDS), writes.getLast().get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("已保存", "该部门在所选时间内已有代理安排，请调整起止时间");
        }
    }

    @Test
    void onlyHrOrAdminCanManageAndHistorySurvivesRevocation(@Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var hr = user(new OaUserDetails(person("hr")));
        var manager = user(new OaUserDetails(person("manager")));
        mvc.perform(get("/delegations").with(manager)).andExpect(status().isForbidden());
        mvc.perform(post("/delegations").with(manager).with(csrf())).andExpect(status().isForbidden());
        var tomorrow = LocalDateTime.now().plusDays(1).toLocalDate().toString();
        mvc.perform(post("/delegations").with(hr).with(csrf()).param("pair", pair("zhangwei"))
                        .param("startDate", tomorrow).param("startTime", "09:00")
                        .param("endDate", tomorrow).param("endTime", "17:00").param("reason", "现场调研"))
                .andExpect(redirectedUrl("/delegations"));
        var id = rules.findAll().stream().filter(r -> "现场调研".equals(r.getReason())).findFirst().orElseThrow().getId();
        var page = mvc.perform(get("/delegations").with(hr)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(page).contains("现场调研", "未开始", "/delegations/" + id + "/revoke", "/js/date-range.js");
        mvc.perform(post("/delegations/" + id + "/revoke").with(hr).with(csrf())).andExpect(redirectedUrl("/delegations"));
        var history = mvc.perform(get("/delegations").with(hr)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(history).contains("现场调研", "已撤销").doesNotContain("/delegations/" + id + "/revoke");
    }
}
