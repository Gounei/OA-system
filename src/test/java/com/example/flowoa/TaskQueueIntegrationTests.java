package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;

import java.time.LocalDate;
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

import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.TodoRepository.Criteria;
import com.example.flowoa.repository.WorkTaskRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ScheduleService;
import com.example.flowoa.service.TodoService;
import com.example.flowoa.service.WorkTaskService;
import com.example.flowoa.service.WorkspaceSearchService;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TaskQueueIntegrationTests {
    @Autowired private EmployeeRepository employees;
    @Autowired private WorkTaskRepository tasks;
    @Autowired private WorkTaskService work;
    @Autowired private TodoService todos;
    @Autowired private ScheduleService calendar;
    @Autowired private WorkspaceSearchService search;

    private final LocalDate due = LocalDate.now().plusDays(3);
    private static final String TITLE = "核对季度项目交付明细";

    private OaUserDetails actor(String name) {
        return new OaUserDetails(employees.findByUsername(name).orElseThrow());
    }

    private WorkTaskForm form(boolean review) {
        var form = new WorkTaskForm();
        form.setClientId(UUID.randomUUID().toString());
        form.setTitle(TITLE);
        form.setAssigneeId(actor("manager").getId());
        form.setDueDate(due.toString());
        form.setDueTime("15:00");
        form.setReviewRequired(review);
        form.setCollaboratorIds(List.of(actor("finance").getId()));
        return form;
    }

    private long revision(Long id) {
        tasks.flush();
        return tasks.findById(id).orElseThrow().getRevision();
    }

    private void change(String username, Long id, String action, WorkTaskForm form) {
        work.change(actor(username).getId(), id, revision(id), action, "已核对明细，请再次复核签章", form);
    }

    private TodoService.Inbox inbox(String name) {
        return todos.inbox(actor(name), "task", 0, new Criteria(TITLE, "all", "asc"));
    }

    private List<ScheduleService.Entry> deadlines(String name) {
        return calendar.days(actor(name).getId(), due, 1).getFirst().events().stream()
                .filter(item -> TITLE.equals(item.title())).toList();
    }

    @Test
    @WithUserDetails("manager")
    void reviewMovesBetweenOwnerAndCreatorWithoutOfferingQuickCompletion(@Autowired WebApplicationContext context)
            throws Exception {
        var creator = actor("zhangwei");
        var id = work.create(creator.getId(), form(true));
        var counts = todos.summary(creator);
        assertThat(inbox("manager").actions()).isEmpty();
        assertThat(inbox("manager").items()).hasSize(1);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(post("/todos/task/" + id).with(csrf()).param("revision", String.valueOf(revision(id)))
                        .param("operation", "complete"))
                .andExpect(flash().attributeExists("error"));
        assertThat(inbox("zhangwei").items()).isEmpty();

        change("manager", id, "complete", null);
        assertThat(todos.summary(creator).task()).isEqualTo(counts.task() + 1);
        assertThat(todos.overview(creator, 4, "task").items()).extracting(TodoService.Item::label).contains("待验收");
        assertThat(inbox("zhangwei").items()).singleElement().satisfies(row -> {
            assertThat(row.action()).isEqualTo("去验收");
            assertThat(row.description()).contains(actor("manager").getFullName());
        });
        assertThat(inbox("zhangwei").actions()).isEmpty();
        assertThat(deadlines("zhangwei")).extracting(ScheduleService.Entry::status).containsExactly("待验收");
        assertThat(inbox("manager").items()).isEmpty();
        assertThat(deadlines("manager")).isEmpty();
        change("zhangwei", id, "return", null);
        assertThat(inbox("zhangwei").items()).isEmpty();
        assertThat(deadlines("manager")).extracting(ScheduleService.Entry::status).containsExactly("进行中");
        change("manager", id, "complete", null);
        change("zhangwei", id, "accept", null);
        assertThat(todos.summary(creator).task()).isEqualTo(counts.task());
        assertThat(deadlines("zhangwei")).isEmpty();
        assertThat(inbox("manager").items()).isEmpty();
    }

    @Test
    void assignedSubtasksShareOneDeadlineAndDoNotExpandVisibility() {
        var id = work.create(actor("zhangwei").getId(), form(false));
        var helper = actor("finance");
        var before = todos.summary(helper).task();
        assertThat(inbox("finance").items()).isEmpty();
        assertThat(inbox("manager").actions()).containsKey("task-" + id);
        assertThat(search.search(helper, TITLE, "tasks", 0).total()).isEqualTo(1);
        assertThat(search.search(actor("admin"), TITLE, "tasks", 0).total()).isZero();
        var edit = new WorkTaskForm();
        edit.setSubtaskAssigneeId(helper.getId());
        for (var name : List.of("准备签收文件", "复核签收记录")) {
            edit.setSubtaskTitle(name);
            change("manager", id, "addSubtask", edit);
        }
        assertThat(todos.summary(helper).task()).isEqualTo(before + 1);
        assertThat(inbox("finance").items()).extracting(TodoService.Item::action).containsExactly("处理子任务");
        assertThat(inbox("finance").actions()).isEmpty();
        assertThat(inbox("manager").actions()).isEmpty();
        assertThat(deadlines("finance")).extracting(ScheduleService.Entry::label).containsExactly("子任务");
        assertThat(deadlines("admin")).isEmpty();
        var subtasks = work.detail(helper.getId(), id, 0).subtasks();
        assertThat(subtasks).hasSize(2);
        for (var subtask : subtasks) {
            edit.setSubtaskId(subtask.id());
            change("finance", id, "toggleSubtask", edit);
        }
        assertThat(todos.summary(helper).task()).isEqualTo(before);
        assertThat(inbox("finance").items()).isEmpty();
        assertThat(deadlines("finance")).isEmpty();
        assertThat(inbox("manager").actions()).containsKey("task-" + id);
        var remove = form(false);
        remove.setCollaboratorIds(List.of());
        change("zhangwei", id, "update", remove);
        assertThat(search.search(helper, TITLE, "tasks", 0).total()).isZero();
    }
}
