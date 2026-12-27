package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.dto.WorkTaskForm;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.WorkTaskRepository;
import com.example.flowoa.service.WorkTaskService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:task-board;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@Transactional
@WithUserDetails("zhangwei")
class TaskBoardTests {
    @Autowired private WorkTaskService tasks;
    @Autowired private WorkTaskRepository records;
    @Autowired private EmployeeRepository employees;
    private MockMvc mvc;
    private Long me, manager, finance;

    @BeforeEach
    void setup(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        me = employees.findByUsername("zhangwei").orElseThrow().getId();
        manager = employees.findByUsername("manager").orElseThrow().getId();
        finance = employees.findByUsername("finance").orElseThrow().getId();
    }

    private Long add(String title, Long creator, Long owner, Long... helpers) {
        var form = new WorkTaskForm();
        form.setClientId(UUID.randomUUID().toString());
        form.setTitle(title);
        form.setAssigneeId(owner);
        form.setDueDate(LocalDate.now().plusDays(1).toString());
        form.setDueTime("16:30");
        form.setCollaboratorIds(List.of(helpers));
        form.setReviewRequired(!creator.equals(owner));
        return tasks.create(creator, form);
    }

    private long revision(Long id) {
        records.flush();
        return records.findById(id).orElseThrow().getRevision();
    }

    private String view(String scope, String mode, String keyword, String lanes) throws Exception {
        return mvc.perform(get("/tasks").param("scope", scope).param("view", mode).param("keyword", keyword)
                        .param("lanes", lanes).param("due", "week"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void separatePagesPreserveFiltersAndClampAfterMovingLastCard() throws Exception {
        var key = "A&B+C%_";
        add("A&B+C其他产品", me, me);
        for (int i = 0; i < 8; i++) add(key + "准备物料" + i, me, me);
        var last = add(key + "确认交期", me, me);
        var review = add(key + "财务确认", me, finance);
        tasks.change(finance, review, revision(review), "complete", "", new WorkTaskForm());
        var page = view("created", "board", key, "1.0.0.0");
        assertThat(page).contains("共 10 项", "确认交期", "财务确认", "验收通过", "退回修改", "上一页",
                        "view=board&amp;lanes=1.0.0.0&amp;listPage=0")
                .doesNotContain("准备物料", "其他产品");
        var target = "/tasks?scope=created&state=active&due=week&keyword=A%26B%2BC%25_&view=board&lanes=1.0.0.0";
        var stamp = Long.toString(revision(last));
        for (var attr : List.of("success", "error")) {
            mvc.perform(post("/tasks/" + last).with(csrf()).param("scope", "created").param("view", "board")
                            .param("lanes", "1.0.0.0").param("due", "week").param("keyword", key)
                            .param("fromBoard", "true").param("operation", "start").param("revision", stamp))
                    .andExpect(redirectedUrl(target)).andExpect(flash().attributeExists(attr));
            records.flush();
        }
        assertThat(view("created", "board", key, "1.0.0.0"))
                .contains("准备物料", "确认交期", "财务确认").doesNotContain("上一页", "其他产品");
    }

    @Test
    void boardDraftShowsLatestProgressAndRequiresASecondExplicitSubmission() throws Exception {
        var id = add("交付材料验收", manager, me);
        var old = revision(id);
        tasks.change(manager, id, old, "comment", "新增清单 <附件>", null);
        var latest = revision(id);
        var draft = "交付说明</textarea>";
        var page = mvc.perform(post("/tasks/" + id).with(csrf()).param("view", "board")
                        .param("fromBoard", "true").param("operation", "complete").param("note", draft)
                        .param("revision", Long.toString(old)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("核对最新进展", "新增清单 &lt;附件&gt;", "交付说明&lt;/textarea&gt;")
                .doesNotContain("交付说明</textarea>");
        assertThat(revision(id)).isEqualTo(latest);
        assertThat(tasks.detail(me, id, 0).task().getStatus()).isEqualTo("OPEN");
        mvc.perform(post("/tasks/" + id).with(csrf()).param("view", "board")
                        .param("fromBoard", "true").param("operation", "complete").param("note", draft)
                        .param("revision", Long.toString(latest)))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("success"));
        assertThat(tasks.detail(me, id, 0).task().isReview()).isTrue();
        assertThat(tasks.detail(me, id, 0).history().getContent().getFirst().getNote()).isEqualTo(draft);
    }

    @Test
    void boardDecisionIsCopyOnlyOnceReviewHasEnded() throws Exception {
        var id = add("已验收的任务", me, manager);
        tasks.change(manager, id, revision(id), "complete", "", null);
        var old = revision(id);
        tasks.change(me, id, old, "accept", "", null);
        var page = mvc.perform(post("/tasks/" + id).with(csrf()).param("view", "board").param("scope", "created")
                        .param("fromBoard", "true").param("operation", "return").param("note", "补充交付记录")
                        .param("revision", Long.toString(old)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("无法继续提交", "补充交付记录", "readonly");
        assertThat(tasks.detail(me, id, 0).task().getStatus()).isEqualTo("DONE");
    }

    @Test
    void collaborationAndChecklistRespectRolesInBothViews() throws Exception {
        add("采购单结算", manager, finance, me);
        add("采购单定价", manager, finance);
        var own = add("采购单核对", manager, me, finance);
        var part = new WorkTaskForm();
        part.setSubtaskTitle("确认凭证");
        part.setSubtaskAssigneeId(finance);
        tasks.change(manager, own, revision(own), "addSubtask", "", part);
        for (var mode : List.of("list", "board")) {
            assertThat(view("collaborating", mode, "采购单", "bad"))
                    .contains("采购单结算").doesNotContain("采购单定价", "采购单核对", "开始任务", "提交验收");
        }
        assertThat(view("mine", "board", "采购单", "0.0.0.0"))
                .contains("采购单核对", "子任务 0/1", "开始任务")
                .doesNotContain("采购单结算", "采购单定价", "提交验收", "完成任务");
    }

    @Test
    void overdueOmitsFinishedAndCancelledTasksAndDoneStartsWithLatestCompletion() throws Exception {
        var first = add("月报汇总", me, me);
        var second = add("月报校对", me, me);
        var late = add("月报归档", me, me);
        var cancelled = add("月报补印", me, me);
        tasks.change(me, first, revision(first), "complete", "", new WorkTaskForm());
        tasks.change(me, second, revision(second), "complete", "", new WorkTaskForm());
        tasks.change(me, cancelled, revision(cancelled), "cancel", "", new WorkTaskForm());
        var page = view("mine", "board", "月报", "0.0.0.0");
        assertThat(page).contains("月报归档").containsSubsequence("月报校对", "月报汇总").doesNotContain("月报补印");
        for (var id : List.of(first, late, cancelled)) {
            records.findById(id).orElseThrow().setDueAt(LocalDate.now().minusDays(1).atStartOfDay());
        }
        records.flush();
        var overdue = mvc.perform(get("/tasks").param("view", "board").param("keyword", "月报")
                        .param("state", "done").param("due", "late"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(overdue).contains("月报归档", "已完成任务不计逾期").doesNotContain("月报校对", "月报汇总", "月报补印");
    }
}
