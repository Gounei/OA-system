package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.*;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.BusinessDetail;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.TodoRepository.Criteria;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TodoTests {
    @Autowired private EmployeeRepository employees;
    @Autowired private ApprovalApplicationRepository applications;
    @Autowired private ApprovalTaskRepository tasks;
    @Autowired private TodoService todos;
    @Autowired private ApplicationService service;
    @Autowired private ApprovalService approvals;
    @Autowired private RequestRules rules;
    @Autowired private NotificationService notices;
    @Autowired private EventService events;
    @Autowired private PaymentService payments;
    @Autowired private ExecutionService execution;
    @Autowired private WorkTaskService work;

    private OaUserDetails user(String name) {
        return new OaUserDetails(employees.findByUsername(name).orElseThrow());
    }

    private List<TodoService.Item> items(String name, String kind) {
        return todos.inbox(user(name), kind, 0).items().getContent();
    }

    private ApplicationForm form(ApplicationType type) {
        var form = new ApplicationForm();
        form.setType(type);
        form.setSubmissionId(UUID.randomUUID());
        form.setTitle("待办核查" + type.getLabel());
        form.setReason("客户现场会议资料");
        form.setPriority(Priority.URGENT);
        var line = new BusinessDetail.Line();
        line.setItem("资料费");
        line.setQuantity("2");
        line.setPrice("350");
        form.getDetails().getLines().add(line);
        form.getDetails().setCategory("合同章");
        form.getDetails().setDocument("V1");
        form.getDetails().setCopies("2");
        return form;
    }

    private void decide(Long id, String actor, String decision) {
        var task = tasks.findByApplicationIdOrderByStepOrderAsc(id).stream()
                .filter(t -> t.getStatus() == TaskStatus.PENDING).findFirst().orElseThrow();
        approvals.decide(task.getId(), user(actor).getId(), decision, "核对申请明细");
    }

    @Test
    void messageReadOrClearDoesNotFinishApprovalAndResubmissionClosesCorrection() {
        var owner = user("zhangwei");
        var manager = user("manager");
        var id = service.submit(owner.getId(), form(ApplicationType.EXPENSE));
        var before = todos.overview(manager, 10);
        assertThat(before.items()).anySatisfy(item -> {
            assertThat(item.urgent()).isTrue();
            assertThat(item.url()).isEqualTo("/applications/" + id + "#decision");
        });
        notices.markAllRead(manager.getId());
        notices.clearRead(manager.getId());
        assertThat(todos.overview(manager, 10)).isEqualTo(before);
        decide(id, "manager", "return");
        assertThat(todos.summary(manager).approval()).isEqualTo(before.summary().approval() - 1);
        assertThat(items("zhangwei", "correction")).extracting(TodoService.Item::url)
                .contains("/applications/" + id + "/revise");
        assertThat(items("lina", "correction")).extracting(TodoService.Item::id).doesNotContain(id);
        service.submit(owner.getId(), rules.revise(id, owner.getId()));
        assertThat(items("zhangwei", "correction")).extracting(TodoService.Item::id).doesNotContain(id);
    }

    private ApprovalApplication approvedExpense(String applicant, String no, String data) {
        var bill = new ApprovalApplication();
        bill.setType(ApplicationType.EXPENSE);
        bill.setTitle("待办测试 " + no);
        bill.setReason("报销交通费");
        bill.setAmount(BigDecimal.TEN);
        bill.setApplicant(employees.findByUsername(applicant).orElseThrow());
        bill.setApplicationNo(no);
        bill.setBusinessData(data);
        bill.setStatus(ApplicationStatus.APPROVED);
        bill.setPriority(Priority.URGENT);
        bill.setCompletedAt(LocalDateTime.of(2020, 1, 1, 9, 0));
        return applications.saveAndFlush(bill);
    }

    @Test
    void financeCanActOnlyOnOtherEmployeesVerifiedAndUnpaidDocuments() {
        var finance = user("finance");
        var before = todos.summary(finance).payment();
        approvedExpense("finance", "SELF", "{}");
        approvedExpense("lina", "LEGACY", null);
        var bill = approvedExpense("lina", "VALID", "{}");
        assertThat(todos.summary(finance).payment()).isEqualTo(before + 1);
        assertThat(items("finance", "payment")).extracting(TodoService.Item::url)
                .contains("/payments?keyword=VALID")
                .doesNotContain("/payments?keyword=SELF", "/payments?keyword=LEGACY");
        assertThat(todos.summary(user("admin")).payment()).isZero();
        payments.register(finance.getId(), bill.getId(), "OA-2601");
        assertThat(todos.summary(finance).payment()).isEqualTo(before);
    }

    @Test
    void onlyRemainingReceiptsAndSealsStayInTheirOwnersQueues() {
        var owner = user("zhangwei");
        var custodian = user("admin");
        long receipts = todos.summary(owner).receipt();
        long seals = todos.summary(custodian).seal();
        var purchase = form(ApplicationType.PROCUREMENT);
        var second = new BusinessDetail.Line();
        second.setItem("纸张");
        second.setQuantity("1");
        second.setPrice("100");
        purchase.getDetails().getLines().add(second);
        var id = service.submit(owner.getId(), purchase);
        for (String actor : List.of("manager", "finance", "admin")) decide(id, actor, "approve");
        execution.register(owner.getId(), id, 0, 2, "A", null);
        assertThat(todos.summary(owner).receipt()).isEqualTo(receipts + 1);
        assertThat(items("zhangwei", "receipt")).extracting(TodoService.Item::url)
                .contains("/applications/" + id + "#execution");
        assertThat(items("admin", "receipt")).extracting(TodoService.Item::id).doesNotContain(id);
        execution.register(owner.getId(), id, 1, 1, "B", null);
        assertThat(todos.summary(owner).receipt()).isEqualTo(receipts);

        var seal = service.submit(owner.getId(), form(ApplicationType.SEAL));
        for (String actor : List.of("manager", "admin2")) decide(seal, actor, "approve");
        execution.register(custodian.getId(), seal, 0, 1, "C", "V1");
        assertThat(todos.summary(custodian).seal()).isEqualTo(seals + 1);
        assertThat(todos.summary(user("admin2")).seal()).isZero();
        assertThat(items("admin", "seal")).extracting(TodoService.Item::id).contains(seal);
        execution.register(custodian.getId(), seal, 0, 1, "D", "V1");
        assertThat(todos.summary(custodian).seal()).isEqualTo(seals);
    }

    @Test
    void invitationLeavesQueueWhenDeclinedOrCancelled() {
        var owner = user("zhangwei").getId();
        var guest = user("manager");
        var count = todos.summary(guest).invitation();
        var meeting = new EventForm();
        meeting.setMeeting(true);
        meeting.setTitle("财务核对会");
        meeting.setLocation("视频会议");
        meeting.setStartDate(LocalDate.now().plusDays(7));
        meeting.setEndDate(meeting.getStartDate());
        meeting.setStartTime("09:00");
        meeting.setEndTime("10:00");
        meeting.setGuestIds(List.of(guest.getId()));
        var id = events.save(owner, null, meeting);
        assertThat(todos.summary(guest).invitation()).isEqualTo(count + 1);
        assertThat(items("manager", "invitation")).extracting(TodoService.Item::url)
                .contains("/calendar/events/" + id + "#replyForm");
        events.respond(id, guest.getId(), events.detail(id, guest.getId()).event().getRevision(), "DECLINED");
        assertThat(todos.summary(guest).invitation()).isEqualTo(count);
        var next = events.save(owner, null, meeting);
        events.cancel(next, owner, events.detail(next, owner).event().getRevision());
        assertThat(todos.summary(guest).invitation()).isEqualTo(count);
    }

    @Test
    @WithUserDetails("finance")
    void tiesAreStableAcrossPagesAndPreviewAndHtmlLinksAreActionable(
            @Autowired WebApplicationContext context) throws Exception {
        for (int n = 0; n < 11; n++) approvedExpense("lina", "BILL-" + n, "{}");
        var finance = user("finance");
        var first = todos.inbox(finance, "payment", -1).items();
        var second = todos.inbox(finance, "payment", 1).items();
        assertThat(first).hasSize(10);
        assertThat(second.getContent()).doesNotContainAnyElementsOf(first.getContent());
        assertThat(second.getContent().getFirst().url()).isEqualTo("/payments?keyword=BILL-10");
        assertThat(todos.preview(finance, 2)).containsExactlyElementsOf(
                todos.inbox(finance, "all", 0).items().getContent().subList(0, 2));
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String html = mvc.perform(get("/todos").param("kind", "payment"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("待登记付款", "href=\"/payments?keyword=BILL-0\"",
                "/todos?kind=payment&amp;page=1").doesNotContain("BILL-10");
    }

    @Test
    void scopedSearchUsesLiteralTextAndStablePageCounts() {
        var finance = user("finance");
        for (int i = 0; i < 12; i++) {
            var a = approvedExpense("lina", "AA%_!-" + i, "{}");
            a.setTitle("交通费报销");
            a.setCompletedAt(a.getCompletedAt().plusDays(i));
        }
        approvedExpense("lina", "AA12Z!-omit", "{}");
        approvedExpense("finance", "AA%_!-self", "{}");
        var query = new Criteria("  aa%_!  ", "urgent", "desc");
        var list = todos.inbox(finance, "payment", 12, query);
        assertThat(list.selected().count()).isEqualTo(12);
        assertThat(list.filters().getFirst().count()).isEqualTo(12);
        assertThat(list.items().getNumber()).isEqualTo(1);
        assertThat(list.items().getContent()).extracting(TodoService.Item::time)
                .containsExactly(LocalDateTime.of(2020, 1, 2, 9, 0), LocalDateTime.of(2020, 1, 1, 9, 0));
        assertThat(todos.inbox(user("manager"), "all", 0, query).items()).isEmpty();
        assertThat(todos.inbox(finance, "payment", 0, new Criteria("AA%_!", "today", "asc")).items()).isEmpty();
    }

    private Long assignedTask(String name, Long assignee) {
        var task = new WorkTaskForm();
        task.setClientId(UUID.randomUUID().toString());
        task.setAssigneeId(assignee);
        task.setTitle(name);
        task.setDetails("核对财务附件");
        task.setDueDate(LocalDate.now().plusDays(2).toString());
        task.setDueTime("14:30");
        return work.create(user("zhangwei").getId(), task);
    }

    @Test
    @WithUserDetails("manager")
    void dashboardAndInboxShareScopeAndQuickActionsRequireOwnershipAndCurrentRevision(
            @Autowired WebApplicationContext context) throws Exception {
        var me = user("manager");
        Long task = assignedTask("核对 A&B+C", me.getId());
        Long foreign = assignedTask("私人财务附件", user("finance").getId());
        var application = service.submit(user("zhangwei").getId(), form(ApplicationType.EXPENSE));
        var number = applications.findById(application).orElseThrow().getApplicationNo();
        assertThat(todos.inbox(me, "approval", 0, new Criteria(number, "today", "asc")).items().getContent())
                .extracting(TodoService.Item::id).containsExactly(application);
        var queue = todos.overview(me, 4, "task");
        assertThat(queue.items()).extracting(TodoService.Item::id).contains(task).doesNotContain(foreign);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var partial = mvc.perform(get("/dashboard/queue").param("queueKind", "task"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(partial).contains("data-version=\"" + queue.hashCode() + "\"", "核对 A&amp;B+C")
                .doesNotContain("私人财务附件", "待办核查", "class=\"app-shell\"");
        var html = mvc.perform(get("/todos")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("核对财务附件", "/todos/task/" + task, "待办核查").doesNotContain("私人财务附件");
        var quick = todos.inbox(me, "task", 0).actions().get("task-" + task);
        String url = "/todos/task/" + task;
        mvc.perform(post(url).param("revision", "0").param("operation", "complete")).andExpect(status().isForbidden());
        mvc.perform(post("/todos/task/" + foreign).with(csrf()).param("revision", "0").param("operation", "complete"))
                .andExpect(flash().attributeExists("error"));
        mvc.perform(post(url).with(csrf()).param("revision", "-1").param("operation", "complete"))
                .andExpect(flash().attributeExists("error"));
        assertThat(todos.inbox(me, "task", 0).actions()).containsKey("task-" + task);
        mvc.perform(post(url).with(csrf()).param("revision", String.valueOf(quick.revision())).param("operation", "complete")
                        .param("kind", "task").param("q", "A&B+C").param("sort", "asc").param("page", "1"))
                .andExpect(redirectedUrl("/todos?kind=task&page=1&q=A%26B%2BC&sort=asc"))
                .andExpect(flash().attributeExists("success"));
        assertThat(todos.inbox(me, "task", 0).actions()).doesNotContainKey("task-" + task);
        assertThat(todos.inbox(user("finance"), "task", 0).actions()).containsKey("task-" + foreign);
    }

    @Test
    @WithUserDetails("manager")
    void answeredInvitationCannotBeOverwrittenByAStaleInbox(@Autowired WebApplicationContext context) throws Exception {
        var me = user("manager");
        var meeting = new EventForm();
        meeting.setMeeting(true);
        meeting.setTitle("供应商交付评审");
        meeting.setLocation("二楼会议区");
        meeting.setNotes("复核验收单");
        meeting.setStartDate(LocalDate.now().plusDays(3));
        meeting.setEndDate(meeting.getStartDate());
        meeting.setStartTime("14:00");
        meeting.setEndTime("15:00");
        meeting.setGuestIds(List.of(me.getId()));
        var id = events.save(user("zhangwei").getId(), null, meeting);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String url = "/todos/invitation/" + id;
        var html = mvc.perform(get("/todos").param("kind", "invitation").param("q", "张伟"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("二楼会议区", "复核验收单", url);
        var quick = todos.inbox(me, "invitation", 0).actions().get("invitation-" + id);
        mvc.perform(post(url).with(csrf()).param("operation", "ACCEPTED").param("revision", String.valueOf(quick.revision())))
                .andExpect(flash().attributeExists("success"));
        mvc.perform(post(url).with(csrf()).param("operation", "DECLINED").param("revision", String.valueOf(quick.revision())))
                .andExpect(flash().attributeExists("error"));
        assertThat(events.detail(id, me.getId()).mine().getResponse()).isEqualTo("ACCEPTED");
        assertThat(todos.inbox(me, "invitation", 0).actions()).doesNotContainKey("invitation-" + id);
    }

    @Test
    @WithUserDetails("manager")
    void filteredTodoOpensTheRequestedApplicationEvenOutsideFirstApprovalPage(
            @Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        Long owner = user("zhangwei").getId();
        for (int i = 0; i < 6; i++) service.submit(owner, form(ApplicationType.EXPENSE));
        var last = service.submit(owner, form(ApplicationType.EXPENSE));
        mvc.perform(get("/approvals").param("selected", last.toString()))
                .andExpect(redirectedUrl("/applications/" + last + "#decision"));
        mvc.perform(get("/approvals").param("page", "1").param("selected", last.toString()))
                .andExpect(status().isOk());
    }
}
