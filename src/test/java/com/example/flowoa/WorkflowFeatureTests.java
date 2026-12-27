package com.example.flowoa;

import static org.assertj.core.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.*;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.FlowEditForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.*;
import com.example.flowoa.service.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class WorkflowFeatureTests {
    private static final ApplicationType EXPENSE = ApplicationType.EXPENSE;
    private static final String JOINT = "财务复核|FINANCE|ALL|BOTH";
    private static final String CONDITIONAL = "部门确认|MANAGER|ANY|BOTH\n费用检查|FINANCE|ANY|LOW\n"
            + "大额复核|FINANCE|ALL|HIGH\n终审|ADMIN|ANY|HIGH";
    @Autowired private WorkflowService workflows;
    @Autowired private EmployeeRepository employees;
    @Autowired private ApplicationService service;
    @Autowired private ApprovalService approvals;
    @Autowired private CopyService copies;
    @Autowired private RequestDocuments documents;
    @Autowired private RequestRules rules;
    @Autowired private ApprovalRouting routing;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private ApprovalApplicationRepository applications;
    @Autowired private NotificationRepository notifications;

    private Long user(String name) {
        return employees.findByUsername(name).orElseThrow().getId();
    }

    private ApplicationForm request(String amount) {
        var form = new ApplicationForm();
        form.setType(EXPENSE);
        form.setSubmissionId(UUID.randomUUID());
        form.setTitle("市场部培训差旅费");
        form.setReason("经办人客户回访交通费用");
        form.setAmount(new BigDecimal(amount));
        return form;
    }

    private FlowEditForm configure(String steps, String threshold) {
        var form = workflows.toForm(EXPENSE);
        form.setThreshold(threshold);
        form.setStepsText(steps);
        workflows.update(EXPENSE, form, user("admin"));
        return form;
    }

    private Long start(String amount) {
        return service.submit(user("zhangwei"), request(amount));
    }

    private Long task(Long id, String actor) {
        return service.detail(id, user(actor)).getActionableTaskId();
    }

    private ApprovalApplication app(Long id) {
        return applications.findById(id).orElseThrow();
    }

    private List<ApprovalTask> chain(Long id) {
        return tasks.findByApplicationIdOrderByStepOrderAsc(id);
    }

    @Test
    void trialMatchesRealRoutesAtCurrencyBoundariesAndPreservesPublishedHistory() {
        var admin = user("admin");
        var owner = user("zhangwei");
        var original = workflows.toForm(EXPENSE);
        var edited = configure(CONDITIONAL, "1000.00");
        long revision = edited.getRevision() + 1;
        for (String v : List.of("999.99", "1000", "1000.01")) {
            var preview = workflows.trial(EXPENSE, edited, owner, v);
            var id = start(v);
            boolean low = v.equals("999.99");
            assertThat(app(id).getRouteNote()).isEqualTo(preview.explanation()).startsWith(low ? "常规" : "加审");
            assertThat(app(id).getTotalSteps()).isEqualTo(low ? 2 : 3);
            assertThat(chain(id)).extracting(ApprovalTask::getStepName)
                    .containsExactlyElementsOf(low ? List.of("部门确认", "费用检查") : List.of("部门确认", "大额复核", "终审"));
            assertThat(app(id).getFlowRevision()).isEqualTo(revision);
            assertThat(app(id).getFlowPublishedAt()).isNotNull();
        }
        var frozen = start("1010");
        configure("一般审批|HR", null);
        assertThat(app(frozen).getFlowRevision()).isEqualTo(revision);
        assertThat(chain(frozen)).hasSize(3);
        assertThat(chain(start("1010"))).hasSize(1);
        assertThat(workflows.history(workflows.getFlow(EXPENSE).getId())).hasSizeGreaterThanOrEqualTo(3);
        assertThatThrownBy(() -> workflows.update(EXPENSE, original, admin)).hasMessageContaining("版本");
        var stale = request("500");
        stale.setFlowRevision(revision);
        assertThatThrownBy(() -> service.submit(owner, stale)).hasMessageContaining("流程已更新");
    }

    @Test
    void requireCompletePathsIndependentVotersAndExactValues() {
        var form = workflows.toForm(EXPENSE);
        form.setThreshold("3");
        form.setStepsText("会签|FINANCE|ALL|HIGH");
        assertThatThrownBy(() -> RoutePlan.parse(EXPENSE, form)).hasMessageContaining("均须");
        form.setStepsText(CONDITIONAL);
        var employee = user("finance");
        assertThatThrownBy(() -> workflows.trial(EXPENSE, form, employee, "3")).hasMessageContaining("至少需要两名");
        var money = RoutePlan.parse(EXPENSE, form);
        assertThatThrownBy(() -> money.select("")).hasMessageContaining("请填写");
        assertThatThrownBy(() -> money.select("3.005")).hasMessageContaining("两位");
        var leave = new ApplicationForm();
        leave.setStartDate(LocalDate.of(2027, 1, 31));
        leave.setEndDate(leave.getStartDate().plusDays(2));
        assertThat(RoutePlan.parse(ApplicationType.LEAVE, form).select(leave).explanation()).contains("3 ≥ 3 天");
        assertThat(RoutePlan.parse(ApplicationType.TRIP, form).select(leave).explanation()).contains("3 ≥ 3 天");
        var seal = RoutePlan.parse(ApplicationType.SEAL, form);
        assertThatThrownBy(() -> seal.select(leave)).hasMessageContaining("份数");
        leave.getDetails().setCopies("2");
        assertThat(seal.select(leave).explanation()).contains("2 < 3 份");
        form.setThreshold("");
        assertThatThrownBy(() -> RoutePlan.parse(EXPENSE, form)).hasMessageContaining("阈值");
        form.setStepsText(JOINT + "\n再次审批|FINANCE");
        assertThatThrownBy(() -> RoutePlan.parse(EXPENSE, form)).hasMessageContaining("同角色");
    }

    @Test
    void roomRouteCountsTheOrganizerAndUsesWholeSeats() {
        var form = workflows.toForm(ApplicationType.ROOM);
        form.setStepsText("人事行政复核|HR|ANY|BOTH\n大型会议复核|ADMIN|ANY|HIGH");
        form.setThreshold("3");
        var plan = RoutePlan.parse(ApplicationType.ROOM, form);
        var request = new ApplicationForm();
        request.setRoomSeats(2);
        assertThat(plan.select(request).explanation()).contains("2 < 3 人");
        request.setRoomSeats(3);
        assertThat(plan.select(request).explanation()).contains("3 ≥ 3 人");
        assertThatThrownBy(() -> plan.select("1.5")).hasMessageContaining("正整数");
        form.setThreshold("52");
        assertThatThrownBy(() -> RoutePlan.parse(ApplicationType.ROOM, form)).hasMessageContaining("超出");
    }

    @Test
    void jointVotesArePersonalAndOnlyLastVoteAdvances() {
        configure(CONDITIONAL, "1000");
        var id = start("1000");
        approvals.decide(task(id, "manager"), user("manager"), "approve", "");
        Long a = task(id, "finance");
        Long b = task(id, "finance2");
        assertThat(a).isNotNull().isNotEqualTo(b);
        assertThatThrownBy(() -> approvals.decide(b, user("finance"), "approve", null)).isInstanceOf(BusinessException.class);
        assertThat(approvals.decide(a, user("finance"), "approve", "").isWaitingForOthers()).isTrue();
        assertThat(app(id).getCurrentStep()).isEqualTo(2);
        assertThat(task(id, "finance")).isNull();
        assertThat(task(id, "finance2")).isEqualTo(b);
        assertThat(notifications.findByLinkAndType("/applications/" + id, NotificationType.TODO))
                .filteredOn(n -> !n.isRead()).extracting(n -> n.getRecipient().getId()).containsExactly(user("finance2"));
        assertThatThrownBy(() -> approvals.decide(a, user("finance"), "approve", "")).hasMessageContaining("已处理");
        approvals.decide(b, user("finance2"), "approve", null);
        assertThat(app(id).getCurrentStep()).isEqualTo(3);
        approvals.decide(task(id, "admin"), user("admin"), "approve", null);
        assertThat(app(id).getStatus()).isEqualTo(ApplicationStatus.APPROVED);
    }

    @Test
    void returnOrRejectionStopsParallelAndFutureVotes() {
        configure(JOINT + "\n终审|ADMIN", "");
        for (String decision : List.of("return", "reject")) {
            var id = start("130");
            approvals.decide(task(id, "finance2"), user("finance2"), decision, "发票缺失");
            assertThat(chain(id)).filteredOn(t -> t.getStatus() == TaskStatus.CANCELLED).hasSize(2);
            assertThat(app(id).getStatus()).isEqualTo(decision.equals("return")
                    ? ApplicationStatus.RETURNED : ApplicationStatus.REJECTED);
        }
    }

    @Test
    void beforeAndAfterPreserveExistingVotesAndRequireIndependentExtraSigner() {
        configure(JOINT, null);
        var id = start("420");
        approvals.decide(task(id, "finance"), user("finance"), "approve", "已核票");
        var actor = user("finance2");
        var pending = task(id, "finance2");
        for (String name : List.of("finance", "finance2", "lina", "zhangwei")) {
            assertThatThrownBy(() -> approvals.addSigner(pending, actor, user(name), "AFTER", "复查"))
                    .isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> approvals.addSigner(pending, actor, user("hr"), "BEFORE", " ")).hasMessageContaining("加签原因");
        approvals.addSigner(pending, actor, user("admin"), "AFTER", "确认预算");
        approvals.addSigner(pending, actor, user("hr"), "BEFORE", "核对出勤");
        assertThat(chain(id)).filteredOn(t -> t.getStatus() == TaskStatus.PENDING).hasSize(1);
        assertThat(task(id, "admin")).isNull();
        assertThatThrownBy(() -> approvals.decide(pending, actor, "approve", "")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> approvals.addSigner(task(id, "hr"), user("hr"), user("admin2"), "AFTER", "转交"))
                .hasMessageContaining("原审批");
        approvals.decide(task(id, "hr"), user("hr"), "approve", "");
        assertThat(task(id, "finance2")).isEqualTo(pending);
        assertThat(task(id, "finance")).isNull();
        approvals.decide(pending, actor, "approve", "");
        assertThat(app(id).getCurrentStep()).isEqualTo(3);
        approvals.decide(task(id, "admin"), user("admin"), "approve", "");
        assertThat(app(id).getStatus()).isEqualTo(ApplicationStatus.APPROVED);
        assertThat(chain(id)).hasSize(4).allMatch(t -> t.getStatus() == TaskStatus.APPROVED);
    }

    @Test
    void copiesArePrivateIdempotentAndSeparateFromDocumentAccess() {
        configure("财务|FINANCE", null);
        var owner = user("zhangwei");
        var recipient = user("lina");
        var form = request("335");
        form.setCcIds(List.of(recipient, recipient));
        documents.save(owner, form);
        var edit = documents.resume(owner, form.getSubmissionId());
        assertThat(edit.getCcIds()).contains(recipient);
        Long id = service.submit(owner, edit);
        assertThat(service.submit(owner, edit)).isEqualTo(id);
        assertThat(copies.recipients(id)).hasSize(1);
        var copy = copies.recipients(id).getFirst();
        assertThat(copies.inbox(recipient, true, app(id).getApplicationNo(), 0)).hasSize(1);
        assertThatThrownBy(() -> service.detail(id, recipient)).hasMessageContaining("权限");
        assertThatThrownBy(() -> copies.read(copy.getId(), owner)).hasMessageContaining("权限");
        assertThatThrownBy(() -> copies.share(id, recipient, List.of(user("hr")))).hasMessageContaining("当前审批人");
        copies.share(id, user("finance"), List.of(recipient, user("hr")));
        assertThat(copies.recipients(id)).hasSize(2);
        var at = copies.read(copy.getId(), recipient).getReadAt();
        assertThat(copies.read(copy.getId(), recipient).getReadAt()).isNotNull().isEqualTo(at);
        assertThat(copies.inbox(recipient, true, app(id).getApplicationNo(), 0)).isEmpty();
        assertThat(notifications.findByLinkAndType("/copies/" + copy.getId(), NotificationType.SYSTEM))
                .hasSize(1).allMatch(Notification::isRead);
    }

    @Test
    void correctionRecomputesPathAndDoesNotInheritApprovalsOrCopies() {
        configure(CONDITIONAL, "1000");
        var owner = user("zhangwei");
        var low = request("999.99");
        low.setCcIds(List.of(user("lina")));
        var first = service.submit(owner, low);
        approvals.decide(task(first, "manager"), user("manager"), "approve", "");
        approvals.decide(task(first, "finance"), user("finance"), "return", "需补计交通费");
        var revised = rules.revise(first, owner);
        revised.setAmount(new BigDecimal("1000.00"));
        var second = service.submit(owner, revised);
        assertThat(app(first).getRouteNote()).startsWith("常规");
        assertThat(app(second).getRouteNote()).startsWith("加审");
        assertThat(app(second).getPreviousId()).isEqualTo(first);
        assertThat(task(second, "manager")).isNotNull();
        assertThat(copies.recipients(second)).isEmpty();
        assertThat(chain(second)).hasSize(3).noneMatch(t -> t.getStatus() == TaskStatus.APPROVED);
    }

    @Test
    void withdrawCancelsPausedVotesAndOutstandingSigners() {
        configure(JOINT, "");
        var id = start("270");
        var a = task(id, "finance");
        var b = task(id, "finance2");
        approvals.addSigner(a, user("finance"), user("hr"), "BEFORE", "需人事确认");
        assertThatThrownBy(() -> approvals.addSigner(b, user("finance2"), user("admin"), "AFTER", "补充"))
                .hasMessageContaining("原审批");
        var member = employees.findByUsername("finance2").orElseThrow();
        assertThatThrownBy(() -> routing.onAccessRemoved(member, Role.FINANCE)).hasMessageContaining("未完成");
        service.withdraw(id, user("zhangwei"));
        assertThat(chain(id)).hasSize(3).allMatch(t -> t.getStatus() == TaskStatus.CANCELLED);
        assertThat(notifications.findByLinkAndType("/applications/" + id, NotificationType.TODO)).isEmpty();
    }

    @Test
    void futureJointMustHaveEnoughPeopleAfterRoleChange(
            @Autowired com.example.flowoa.service.EmployeeService people) {
        configure("部门确认|MANAGER|ANY|BOTH\n" + JOINT, null);
        var id = start("80.00");
        var waiting = chain(id).getLast();
        assertThat(waiting.isJoint()).isTrue();
        assertThat(waiting.getApprover()).isNull();
        assertThatThrownBy(() -> people.toggleEnabled(user("finance2"), user("admin")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("后续会签");
    }
}
