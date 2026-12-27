package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.domain.WorkTask;
import com.example.flowoa.domain.WorkTaskLog;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.EmployeeChoice;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.repository.WorkTaskRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:work-task;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
class WorkTaskTests {
    @Autowired private WorkTaskService tasks;
    @Autowired private WorkTaskSources sources;
    @Autowired private WorkTaskRepository records;
    @Autowired private EmployeeRepository employees;
    @Autowired private EmployeeService people;
    @Autowired private NotificationRepository notifications;
    @Autowired private ApplicationService applications;
    @Autowired private EventService calendar;
    @Autowired private ChatService chat;
    @Autowired private ScheduleService schedule;
    @Autowired private TodoService todos;
    @Autowired private WorkspaceSearchService search;

    private Long creator, assignee, other, admin;
    private final LocalDate due = LocalDate.now().plusWeeks(2);

    @BeforeEach
    void setup() {
        creator = user("zhangwei").getId();
        assignee = user("manager").getId();
        other = user("finance").getId();
        admin = user("admin").getId();
    }

    private OaUserDetails user(String username) {
        return new OaUserDetails(employees.findByUsername(username).orElseThrow());
    }

    private WorkTaskForm form(String title, Long employee) {
        var form = new WorkTaskForm();
        form.setClientId(UUID.randomUUID().toString());
        form.setTitle(title);
        form.setDetails("仅创建人和负责人可读的说明");
        form.setAssigneeId(employee);
        form.setDueDate(due.toString());
        form.setDueTime("11:30");
        return form;
    }

    @Test
    @Transactional
    @WithUserDetails("admin")
    void pickerPagesNamesakesAndKeepsAnAssigneeOutsideFirstPage(@Autowired WebApplicationContext context)
            throws Exception {
        var department = employees.findById(admin).orElseThrow().getDepartment();
        for (int i = 0; i < 30; i++) {
            var employee = new Employee();
            employee.setFullName("A同名员工");
            employee.setEmployeeNo("PICK" + i);
            employee.setUsername("picker" + i);
            employee.setEmail("picker" + i + "@example.test");
            employee.setRole(Role.EMPLOYEE);
            employee.setDepartment(department);
            employee.setPasswordHash("unused");
            employees.save(employee);
        }
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var first = employees.firstChoices();
        assertThat(first).hasSize(25).extracting(EmployeeChoice::id).doesNotContain(admin, assignee);
        var editor = sources.editor(admin, form("新建任务", admin));
        assertThat(editor.people()).hasSize(26).extracting(EmployeeChoice::id).containsOnlyOnce(admin);
        assertThat(editor.people().hasNext()).isTrue();
        var id = tasks.create(admin, form("指定非首屏负责人", assignee));
        assertThat(tasks.detail(admin, id, 0).people()).hasSize(26)
                .extracting(EmployeeChoice::id).containsOnlyOnce(assignee);
        for (String path : List.of("/tasks/new", "/tasks/" + id, "/workflow/LEAVE/edit")) {
            String html = mvc.perform(get(path)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(html).contains("data-directory=\"single\"", "PICK24").doesNotContain("PICK25");
        }
        mvc.perform(get("/api/people").param("self", "true").param("q", "同名员工").param("page", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.items[0].code").value("PICK25")).andExpect(jsonPath("$.more").value(false));
        mvc.perform(get("/api/people").param("self", "true").param("q", "pick29"))
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].code").value("PICK29"))
                .andExpect(jsonPath("$.items[0].email").doesNotExist());
        String code = employees.findById(admin).orElseThrow().getEmployeeNo();
        mvc.perform(get("/api/people").param("q", code)).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get("/api/people").param("self", "true").param("q", code))
                .andExpect(jsonPath("$.items[0].id").value(admin.intValue()));
    }

    @Test
    @WithUserDetails("manager")
    void staleProgressIsEscapedAndRetryUsesLatestRevision(@Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var id = tasks.create(creator, form("进展冲突", assignee));
        long old = current(id).getRevision();
        tasks.change(assignee, id, old, "start", "", null);
        var body = mvc.perform(post("/tasks/" + id).with(csrf()).param("operation", "comment")
                .param("note", "未提交</textarea>").param("revision", "" + old))
                .andExpect(status().isOk()).andExpect(model().attributeExists("taskFlow"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("未提交&lt;/textarea&gt;", "progressError", "autofocus");
        assertThat(tasks.detail(assignee, id, 0).history()).hasSize(2);
        mvc.perform(post("/tasks/" + id).with(csrf()).param("operation", "comment")
                .param("note", "重新确认").param("revision", "" + current(id).getRevision()))
                .andExpect(status().is3xxRedirection());
        assertThat(tasks.detail(assignee, id, 0).history()).hasSize(3);
        tasks.change(creator, id, current(id).getRevision(), "cancel", "", null);
    }

    private WorkTask current(Long id) {
        records.flush();
        return records.findById(id).orElseThrow();
    }

    private List<String> hits(String username, String keyword) {
        return search.search(user(username), keyword, "tasks", 0).sections().stream()
                .flatMap(section -> section.items().stream()).map(WorkspaceSearchService.Row::url).toList();
    }

    @Test
    @Transactional
    void idempotentCreationRoleBoundChangesAndVersionedHistory() {
        var form = form("  制定交付计划  ", assignee);
        var id = tasks.create(creator, form);
        assertThat(tasks.create(creator, form)).isEqualTo(id);
        assertThat(notifications.findByLinkAndType("/tasks/" + id, NotificationType.SYSTEM)).singleElement()
                .satisfies(n -> assertThat(n.getRecipient().getId()).isEqualTo(assignee));
        var created = tasks.detail(creator, id, 0);
        assertThat(created.supervisor()).isTrue();
        assertThat(created.mine()).isFalse();
        assertThat(created.task().getTitle()).isEqualTo("制定交付计划");
        assertThat(created.task().getDetails()).isEqualTo(form.getDetails());
        assertThat(created.history()).hasSize(1);
        var assigned = tasks.detail(assignee, id, 0);
        assertThat(assigned.mine()).isTrue();
        assertThat(assigned.people()).isEmpty();
        long initial = assigned.task().getRevision();
        assertThatThrownBy(() -> tasks.detail(admin, id, 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tasks.change(creator, id, initial, "start", "", form)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tasks.change(assignee, id, initial, "cancel", "", form)).isInstanceOf(BusinessException.class);
        tasks.change(assignee, id, initial, "start", "", form);
        assertThat(current(id).getStatus()).isEqualTo("DOING");
        assertThatThrownBy(() -> tasks.change(creator, id, initial, "cancel", "", form)).hasMessageContaining("已更新");
        tasks.change(assignee, id, current(id).getRevision(), "comment", "已核对范围", form);
        tasks.change(assignee, id, current(id).getRevision(), "complete", "已发出", form);
        assertThat(current(id).getStatus()).isEqualTo("DONE");
        assertThatThrownBy(() -> tasks.change(assignee, id, current(id).getRevision(), "reopen", "", form))
                .isInstanceOf(BusinessException.class);
        tasks.change(creator, id, current(id).getRevision(), "reopen", "", form);
        var next = form("转交", other);
        tasks.change(creator, id, current(id).getRevision(), "assign", "", next);
        assertThatThrownBy(() -> tasks.detail(assignee, id, 0)).isInstanceOf(BusinessException.class);
        assertThat(notifications.findByLinkAndType("/tasks/" + id, NotificationType.SYSTEM))
                .noneMatch(n -> n.getRecipient().getId().equals(assignee));
        assertThat(tasks.detail(other, id, 0).history()).extracting(WorkTaskLog::getAction)
                .containsExactly("转交任务", "重开任务", "完成任务", "更新进展", "开始任务", "新建任务");
    }

    @Test
    @Transactional
    @WithUserDetails("zhangwei")
    void flowUsesOnlyRecordedTransitionsAcrossHistoryPages(@Autowired WebApplicationContext context) throws Exception {
        var id = tasks.create(creator, form("流转检查", assignee));
        tasks.change(assignee, id, current(id).getRevision(), "start", "取消任务", null);
        for (int i = 0; i < 21; i++) {
            tasks.change(assignee, id, current(id).getRevision(), "comment", "完成任务 → 重开任务 " + i, null);
        }
        tasks.change(creator, id, current(id).getRevision(), "edit", "", form("收回任务", other));
        var change = form("调整期限", assignee);
        change.setDueTime("15:00");
        tasks.change(creator, id, current(id).getRevision(), "assign", "", change);
        change.setAssigneeId(other);
        tasks.change(creator, id, current(id).getRevision(), "assign", "", change);
        tasks.change(other, id, current(id).getRevision(), "complete", "转交任务", null);
        tasks.change(creator, id, current(id).getRevision(), "reopen", "", null);
        tasks.change(creator, id, current(id).getRevision(), "cancel", "新建任务", null);

        var first = tasks.detail(creator, id, 0);
        assertThat(first.history().getTotalPages()).isEqualTo(2);
        var flow = first.flow();
        assertThat(flow).extracting(WorkTaskService.FlowStep::kind)
                .containsExactly("create", "start", "transfer", "complete", "reopen", "cancel");
        assertThat(flow).extracting(WorkTaskService.FlowStep::status)
                .containsExactly("OPEN", "DOING", "OPEN", "DONE", "OPEN", "CANCELLED");
        assertThat(flow.get(2).note()).isEqualTo(user("manager").getFullName() + " → " + user("finance").getFullName());
        assertThat(flow.get(3).actorName()).isEqualTo(user("finance").getFullName());
        assertThat(flow.get(4).note()).isEqualTo(user("finance").getFullName() + " 负责");
        assertThat(List.of(flow.get(1), flow.get(3), flow.get(5))).allMatch(step -> step.note().isEmpty());
        assertThat(flow.getLast().createdAt()).isEqualTo(first.history().getContent().getFirst().getCreatedAt());
        assertThat(flow.getLast().statusLabel()).isEqualTo(first.task().getStatusLabel());
        assertThat(tasks.detail(other, id, 1).flow()).isEqualTo(flow);
        assertThatThrownBy(() -> tasks.detail(assignee, id, 1)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tasks.detail(admin, id, 0)).isInstanceOf(BusinessException.class);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/tasks/" + id).param("page", "1")).andExpect(status().isOk())
                .andExpect(model().attribute("taskFlow", flow));
    }

    @Test
    @Transactional
    void deadlineTodoAndSearchFollowTheCurrentAssigneeAndEscapeWildcards() {
        var manager = user("manager");
        long before = todos.summary(manager).task();
        var form = form("项目_A%验收", assignee);
        form.setDueTime("00:00");
        var id = tasks.create(creator, form);
        String url = "/tasks/" + id;
        tasks.create(creator, form("项目XA任意验收", creator));
        assertThat(hits("zhangwei", "项目_a%")).containsExactly(url);
        assertThat(hits("manager", "项目_a%")).containsExactly(url);
        assertThat(hits("admin", "项目_a%")).isEmpty();
        assertThat(hits("manager", "仅创建人和负责人可读的说明")).isEmpty();
        assertThat(tasks.list(creator, false, "active", "项目_a%", 0)).extracting(WorkTask::getId).containsExactly(id);
        assertThat(todos.summary(manager).task()).isEqualTo(before + 1);
        assertThat(todos.inbox(manager, "task", 0).items()).anySatisfy(i -> {
            assertThat(i.url()).isEqualTo(url);
            assertThat(i.time()).isEqualTo(due.atStartOfDay());
            assertThat(i.urgent()).isFalse();
        });
        var days = schedule.days(assignee, due.minusDays(1), 2);
        assertThat(days.getFirst().events()).noneMatch(e -> url.equals(e.url()));
        assertThat(days.getLast().events()).anyMatch(e -> url.equals(e.url()) && "00:00 截止".equals(e.getTimeLabel()));
        current(id).setDueAt(LocalDateTime.now().minusHours(2));
        records.flush();
        assertThat(tasks.list(assignee, true, "late", "项目", 0)).extracting(WorkTask::getId).containsExactly(id);
        assertThat(todos.inbox(manager, "task", 0).items()).anyMatch(i -> i.urgent() && url.equals(i.url()));
        tasks.change(creator, id, current(id).getRevision(), "assign", "", form);
        tasks.change(assignee, id, current(id).getRevision(), "complete", "", form);
        assertThat(todos.summary(manager).task()).isEqualTo(before);
        assertThat(schedule.days(assignee, due, 1).getFirst().events()).noneMatch(e -> url.equals(e.url()));
        assertThat(tasks.list(assignee, true, "done", "验收", 0)).extracting(WorkTask::getId).containsExactly(id);
        assertThat(hits("manager", "项目_a%")).containsExactly(url);
    }

    @Test
    @Transactional
    void deadlinesCombineWithScopeStatusAndTitleWithoutCrossingMidnightBoundaries() {
        var today = LocalDate.now().atStartOfDay();
        var previous = tasks.create(creator, form("时间筛选前一日", assignee));
        var start = tasks.create(creator, form("时间筛选首日", assignee));
        var end = tasks.create(creator, form("时间筛选最后一日", assignee));
        var outside = tasks.create(creator, form("时间筛选下周", assignee));
        var separate = tasks.create(creator, form("时间筛选其他人", other));
        current(previous).setDueAt(today.minusMinutes(1));
        current(start).setDueAt(today);
        current(end).setDueAt(today.plusDays(7).minusMinutes(1));
        current(outside).setDueAt(today.plusDays(7));
        current(separate).setDueAt(today.plusHours(2));
        records.flush();

        assertThat(tasks.list(assignee, true, "active", "today", "时间筛选", 0)).extracting(WorkTask::getId)
                .containsExactly(start);
        assertThat(tasks.list(assignee, true, "open", "week", "时间筛选", 0)).extracting(WorkTask::getId)
                .containsExactly(start, end);
        assertThat(tasks.list(creator, false, "active", "today", "时间筛选", 0)).extracting(WorkTask::getId)
                .containsExactly(start, separate);
        assertThat(tasks.list(other, true, "active", "today", "首日", 0)).isEmpty();
        tasks.change(assignee, previous, current(previous).getRevision(), "start", "", null);
        assertThat(tasks.list(assignee, true, "doing", "late", "时间筛选", 0)).extracting(WorkTask::getId)
                .containsExactly(previous);
        tasks.change(assignee, previous, current(previous).getRevision(), "complete", "", null);
        assertThat(tasks.list(assignee, true, "active", "late", "前一日", 0)).isEmpty();
    }

    @Test
    @Transactional
    void onlyCreatorCanEditOpenTaskAndCannotChangeItsSourceOrAssigneeDuringAnEdit() {
        var original = form("旧任务名", assignee);
        var id = tasks.create(creator, original);
        var change = form("修订任务名", other);
        change.setDetails("本次变更说明");
        change.setMeetingId(999L);
        long revision = current(id).getRevision();
        for (var person : List.of(assignee, admin)) {
            assertThatThrownBy(() -> tasks.change(person, id, revision, "edit", "", change))
                    .isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> tasks.change(creator, id, revision, "edit", "", original))
                .hasMessageContaining("没有变化");
        tasks.change(creator, id, revision, "edit", "", change);
        var edited = current(id);
        assertThat(edited.getTitle()).isEqualTo(change.getTitle());
        assertThat(edited.getDetails()).isEqualTo(change.getDetails());
        assertThat(edited.getMeetingId()).isNull();
        assertThat(edited.getAssignee().getId()).isEqualTo(assignee);
        assertThat(edited.getRevision()).isGreaterThan(revision);
        var entry = tasks.detail(assignee, id, 0).history().getContent().getFirst();
        assertThat(entry.getAction()).isEqualTo("修改任务");
        assertThat(entry.getNote()).contains(original.getTitle(), change.getTitle(), "已更新任务说明")
                .doesNotContain(change.getDetails());
        assertThat(notifications.findByLinkAndType("/tasks/" + id, NotificationType.SYSTEM))
                .anyMatch(n -> n.getRecipient().getId().equals(assignee) && n.getTitle().contains(change.getTitle()));
        assertThatThrownBy(() -> tasks.change(creator, id, revision, "edit", "", original)).hasMessageContaining("已更新");
        tasks.change(assignee, id, edited.getRevision(), "complete", "", null);
        long completed = current(id).getRevision();
        assertThatThrownBy(() -> tasks.change(creator, id, completed, "edit", "", original))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @Transactional
    @WithUserDetails("zhangwei")
    void listAndHistoryKeepIndependentPagesAndRejectExternalReturnTargets(@Autowired WebApplicationContext context)
            throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String keyword = "A&B+C";
        Long id = null;
        for (int i = 0; i < 13; i++) {
            id = tasks.create(creator, form(keyword + i, assignee));
            current(id).setDueAt(LocalDate.now().plusDays(1).atTime(10, i));
        }
        records.flush();
        String list = mvc.perform(get("/tasks").param("scope", "created").param("state", "open")
                        .param("due", "week").param("keyword", keyword).param("page", "1"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String filters = "?scope=created&amp;state=open&amp;due=week&amp;keyword=A%26B%2BC";
        assertThat(list).contains("A&amp;B+C12", "明天 10:12", "/tasks/new" + filters + "&amp;listPage=1")
                .doesNotContain("A&amp;B+C11");
        var editor = mvc.perform(get("/tasks/new").param("scope", "created").param("state", "open")
                        .param("due", "week").param("keyword", keyword).param("listPage", "1"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(editor).contains("action=\"/tasks" + filters + "&amp;listPage=1\"")
                .containsOnlyOnce(">取消</a>")
                .containsSubsequence("/tasks" + filters + "&amp;page=1", "/tasks" + filters + "&amp;page=1");
        String task = "/tasks/" + id;
        var result = mvc.perform(post(task).with(csrf()).param("scope", "created").param("state", "open")
                        .param("due", "week").param("keyword", keyword).param("listPage", "1")
                        .param("returnUrl", "//example.org").param("operation", "edit")
                        .param("revision", Long.toString(current(id).getRevision()))
                        .param("title", keyword + "12 <script>").param("details", "改为下午执行"))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse();
        String next = result.getRedirectedUrl();
        assertThat(next).isEqualTo(task + "?scope=created&state=open&due=week&keyword=A%26B%2BC&listPage=1");
        var detail = mvc.perform(get(java.net.URI.create(next))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(detail).contains("A&amp;B+C12 &lt;script&gt;", "改为下午执行",
                "/tasks?scope=created&amp;state=open&amp;due=week&amp;keyword=A%26B%2BC&amp;page=1");
        var stale = mvc.perform(post(task).with(csrf()).param("operation", "edit")
                        .param("revision", "-1").param("title", "暂存用户输入").param("details", "待重新校对"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(stale).contains("暂存用户输入", "待重新校对", "value=\"addSubtask\"")
                .containsOnlyOnce(">打开最新版本</a>").doesNotContain("保存修改");
    }

    @Test
    @Transactional
    void meetingRequiresCurrentOrganizerAndRechecksGuestsOnSubmissionAndTransfer() {
        var f = new EventForm();
        f.setTitle("仅限参会人的计划评审");
        f.setMeeting(true);
        f.setGuestIds(List.of(assignee, other));
        f.setLocation("线上会议");
        f.setStartDate(due);
        f.setEndDate(due);
        f.setStartTime("09:00");
        f.setEndTime("10:00");
        var meeting = calendar.save(creator, null, f);
        var form = form("确认交付时间", other);
        form.setMeetingId(meeting);
        assertThat(sources.editor(creator, form).people()).extracting(EmployeeChoice::id)
                .containsExactlyInAnyOrder(creator, assignee, other);
        assertThatThrownBy(() -> tasks.create(assignee, form)).isInstanceOf(BusinessException.class);
        var revision = calendar.detail(meeting, creator).event().getRevision();
        calendar.respond(meeting, other, revision, "DECLINED");
        assertThatThrownBy(() -> tasks.create(creator, form)).isInstanceOf(BusinessException.class);
        assertThat(sources.editor(creator, form).people()).extracting(EmployeeChoice::id).doesNotContain(other);
        form.setAssigneeId(assignee);
        var id = tasks.create(creator, form);
        assertThat(tasks.meetingActions(meeting, creator)).extracting(WorkTaskService.Action::id).containsExactly(id);
        assertThat(tasks.meetingActions(meeting, assignee)).extracting(WorkTaskService.Action::id).containsExactly(id);
        assertThat(tasks.meetingActions(meeting, admin)).isEmpty();
        assertThatThrownBy(() -> tasks.change(creator, id, current(id).getRevision(), "assign", "", form("转交", other)))
                .isInstanceOf(BusinessException.class);
        var edit = calendar.edit(meeting, creator);
        edit.setGuestIds(List.of());
        calendar.save(creator, meeting, edit);
        var origin = tasks.detail(assignee, id, 0).origin();
        assertThat(origin.url()).isNull();
        assertThat(origin.label()).doesNotContain(f.getTitle());
        calendar.cancel(meeting, creator, calendar.detail(meeting, creator).event().getRevision());
        form.setClientId(UUID.randomUUID().toString());
        form.setAssigneeId(creator);
        assertThatThrownBy(() -> tasks.create(creator, form)).isInstanceOf(BusinessException.class);
    }

    @Test
    @Transactional
    void directMessageIsLimitedToBothParticipantsAndCannotBeCombinedWithOtherSources() {
        long message = chat.send(creator, assignee, "落实合同\n第二行保密说明", UUID.randomUUID().toString());
        var form = form("跟进合同", assignee);
        form.setMessageId(message);
        var editor = sources.editor(assignee, form);
        assertThat(editor.origin().suggestion()).isEqualTo("落实合同");
        assertThat(editor.people()).extracting(EmployeeChoice::id).containsExactlyInAnyOrder(creator, assignee);
        assertThatThrownBy(() -> sources.editor(admin, form)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tasks.create(other, form)).isInstanceOf(BusinessException.class);
        form.setAssigneeId(other);
        assertThatThrownBy(() -> tasks.create(creator, form)).isInstanceOf(BusinessException.class);
        assertThat(sources.editor(creator, form).people()).extracting(EmployeeChoice::id).doesNotContain(other);
        form.setAssigneeId(assignee);
        form.setApplicationId(1L);
        assertThatThrownBy(() -> tasks.create(creator, form)).isInstanceOf(BusinessException.class);
        form.setApplicationId(null);
        var id = tasks.create(creator, form);
        assertThat(tasks.detail(assignee, id, 0).origin().url()).isEqualTo("/chat/" + creator + "?messageId=" + message);
        assertThatThrownBy(() -> tasks.change(creator, id, current(id).getRevision(), "assign", "", form("转交", admin)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @Transactional
    void approvalFollowUpIsPersonalAndRequiresOriginalAccess() {
        var request = new ApplicationForm();
        request.setType(ApplicationType.EXPENSE);
        request.setTitle("会议现场差旅报销");
        request.setReason("报销会议往返高铁票");
        request.setAmount(new BigDecimal("360"));
        request.setSubmissionId(UUID.randomUUID());
        var original = applications.submit(creator, request);
        var form = form("跟进个人申请", assignee);
        form.setApplicationId(original);
        assertThat(sources.editor(creator, form).people()).extracting(EmployeeChoice::id).containsExactly(creator);
        assertThatThrownBy(() -> tasks.create(creator, form)).isInstanceOf(BusinessException.class);
        form.setAssigneeId(other);
        assertThatThrownBy(() -> tasks.create(other, form)).isInstanceOf(BusinessException.class);
        form.setAssigneeId(creator);
        var id = tasks.create(creator, form);
        assertThat(tasks.detail(creator, id, 0).origin().url()).isEqualTo("/applications/" + original);
        assertThatThrownBy(() -> tasks.detail(assignee, id, 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tasks.change(creator, id, current(id).getRevision(), "assign", "", form("转交", assignee)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @Transactional
    @WithUserDetails("admin")
    void disablePagePreviewsTransfersWithoutOfferingSelfReviewOrRevealingDetails(
            @Autowired WebApplicationContext context) throws Exception {
        var reviewer = user("lina").getId();
        var form = form("内部项目交付复核", assignee);
        form.setReviewRequired(true);
        tasks.create(reviewer, form);
        var shared = form("内部项目协同事项", reviewer);
        shared.setCollaboratorIds(List.of(assignee));
        tasks.create(reviewer, shared);
        assertThat(people.handoverPreview(reviewer, admin).candidates()).extracting(Employee::getId)
                .contains(other).doesNotContain(assignee, reviewer, admin);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var html = mvc.perform(get("/employees/" + reviewer + "/toggle")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("1 项任务的验收职责", "1 项协作任务", "name=\"successorId\"")
                .doesNotContain(form.getTitle(), shared.getTitle(), form.getDetails());
    }

    @Test
    @Transactional
    @WithUserDetails("finance")
    void successorCanSeeReviewInInboxAndBoardWhileOriginalCreatorRemainsOnRecord(
            @Autowired WebApplicationContext context) throws Exception {
        var reviewer = user("lina");
        var form = form("复核季度发票归档", assignee);
        form.setReviewRequired(true);
        var id = tasks.create(reviewer.getId(), form);
        tasks.change(assignee, id, current(id).getRevision(), "complete", "", null);
        var next = user("finance");
        long before = todos.summary(next).task();
        people.toggleEnabled(reviewer.getId(), admin, true, null, next.getId());
        assertThat(todos.summary(next).task()).isEqualTo(before + 1);
        assertThat(todos.inbox(next, "task", 0).items()).anyMatch(row -> id.equals(row.id()));
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var board = mvc.perform(get("/tasks").param("view", "board").param("scope", "created")
                        .param("keyword", form.getTitle())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(board).contains(form.getTitle(), "验收通过");
        var page = mvc.perform(get("/tasks/" + id)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(page).contains("创建人</dt><dd>" + reviewer.getFullName(),
                "验收人</dt><dd>" + next.getFullName(), "验收通过");
        tasks.change(next.getId(), id, current(id).getRevision(), "accept", "", null);
        assertThat(todos.summary(next).task()).isEqualTo(before);
    }

    @Test
    @Transactional
    void disablingAssigneeReturnsOnlyOpenAssignmentsAndReopeningNeverRoutesToDisabledAccount() {
        var assigned = tasks.create(assignee, form("待办回收", creator));
        var personal = tasks.create(creator, form("个人备忘", creator));
        var done = tasks.create(assignee, form("既往完成", creator));
        tasks.change(creator, assigned, current(assigned).getRevision(), "start", "", null);
        tasks.change(creator, done, current(done).getRevision(), "complete", "", null);
        people.toggleEnabled(creator, admin);
        assertThat(current(assigned).getAssignee().getId()).isEqualTo(assignee);
        assertThat(current(assigned).getStatus()).isEqualTo("OPEN");
        assertThat(current(personal).getAssignee().getId()).isEqualTo(creator);
        assertThat(current(done).getAssignee().getId()).isEqualTo(creator);
        var returned = tasks.detail(assignee, assigned, 0);
        assertThat(returned.history().getContent().getFirst().getAction()).isEqualTo("收回任务");
        assertThat(returned.flow()).extracting(WorkTaskService.FlowStep::kind).containsExactly("create", "start", "recall");
        assertThat(returned.flow().getLast().actorName()).isEqualTo(user("admin").getFullName());
        assertThat(returned.flow().getLast().status()).isEqualTo("OPEN");
        assertThatThrownBy(() -> tasks.detail(creator, assigned, 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tasks.create(assignee, form("无效指派", creator))).isInstanceOf(BusinessException.class);
        tasks.change(assignee, done, current(done).getRevision(), "reopen", "", null);
        assertThat(current(done).getAssignee().getId()).isEqualTo(assignee);
        assertThat(tasks.detail(assignee, done, 0).flow()).extracting(WorkTaskService.FlowStep::kind)
                .containsExactly("create", "complete", "reopen");
    }

    @Test
    @Transactional
    void invalidDeadlinesClientIdAndBlankTitleCannotCreateRecords() {
        var form = form("检查输入", assignee);
        form.setDueDate(due.minusWeeks(3).toString());
        assertThatThrownBy(() -> tasks.create(creator, form)).hasMessageContaining("截止时间");
        form.setDueDate(due.toString());
        form.setDueTime("25:00");
        assertThatThrownBy(() -> tasks.create(creator, form)).isInstanceOf(BusinessException.class);
        form.setDueTime("11:30");
        form.setTitle("  ");
        assertThatThrownBy(() -> tasks.create(creator, form)).hasMessageContaining("名称");
        form.setTitle("检查输入");
        form.setClientId("invalid");
        assertThatThrownBy(() -> tasks.create(creator, form)).isInstanceOf(BusinessException.class);
        assertThat(tasks.list(creator, false, "active", "检查输入", 0)).isEmpty();
    }

    @Test
    void concurrentRetriesCreateOnceAndCompetingChangesCannotOverwriteEachOther() throws Exception {
        var form = form("并发验证", assignee);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CyclicBarrier(2);
            var creates = List.of(1, 2).stream().map(i -> pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return tasks.create(creator, form);
            })).toList();
            Long id = creates.getFirst().get(15, TimeUnit.SECONDS);
            assertThat(creates.getLast().get(15, TimeUnit.SECONDS)).isEqualTo(id);
            long revision = records.findById(id).orElseThrow().getRevision();
            var changes = List.of(creator, assignee).stream().map(actor -> pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                try {
                    tasks.change(actor, id, revision, actor.equals(creator) ? "cancel" : "complete", "", form);
                    return "成功";
                } catch (BusinessException conflict) {
                    assertThat(conflict.getMessage()).contains("已更新");
                    return "过期";
                }
            })).toList();
            assertThat(List.of(changes.getFirst().get(15, TimeUnit.SECONDS), changes.getLast().get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("成功", "过期");
            assertThat(tasks.detail(creator, id, 0).history()).hasSize(2);
        }
    }
}
