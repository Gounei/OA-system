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

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Notification;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.NotificationService;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class NotificationCenterTests {
    @Autowired private EmployeeRepository employees;
    @Autowired private NotificationRepository notices;
    @Autowired private NotificationService service;
    private Employee owner;
    private Employee other;

    @BeforeEach
    void users() {
        owner = employees.findByUsername("zhangwei").orElseThrow();
        other = employees.findByUsername("manager").orElseThrow();
    }

    private Long send(Employee to, String title, String text, NotificationType type, boolean read) {
        var n = new Notification();
        n.setTitle(title);
        n.setContent(text);
        n.setCreatedAt(LocalDateTime.of(2026, 4, 7, 13, 0));
        n.setType(type);
        n.setRecipient(to);
        n.setRead(read);
        n.setLink("/tasks/123");
        return notices.save(n).getId();
    }

    @Test
    void combinedFiltersApplyBeforePagingAndTreatWildcardsLiterally() {
        String key = "AC!_%";
        var first = send(owner, key, "提交申请", NotificationType.TODO, false);
        var second = send(owner, "提交申请", key, NotificationType.TODO, false);
        var read = send(owner, key, "提交申请", NotificationType.TODO, true);
        var system = send(owner, key, "提交申请", NotificationType.SYSTEM, false);
        send(owner, "AC!A123", "提交申请", NotificationType.TODO, false);
        send(other, key, "提交申请", NotificationType.TODO, false);

        assertThat(service.page(owner.getId(), false, NotificationType.TODO, "ac!_%", 0))
                .extracting(Notification::getId).containsExactly(second, first);
        assertThat(service.page(owner.getId(), true, NotificationType.TODO, key, 0))
                .extracting(Notification::getId).containsExactly(read);
        assertThat(service.page(owner.getId(), null, null, key, 0))
                .extracting(Notification::getId).containsExactly(system, read, second, first);
    }

    @Test
    void readOnlyChangesSelectedUnreadRowsForThisRecipient() {
        var id = owner.getId();
        var a = send(owner, "本人未读", "甲", NotificationType.TODO, false);
        var b = send(owner, "本人未读", "乙", NotificationType.SYSTEM, false);
        var skipped = send(owner, "同页未选", "丙", NotificationType.TODO, false);
        var foreign = send(other, "他人消息", "丁", NotificationType.APPROVAL, false);
        long before = service.unreadCount(id);
        var ids = List.of(a, a, b, foreign, Long.MAX_VALUE);
        assertThat(service.markRead(id, ids)).isEqualTo(2);
        assertThat(service.unreadCount(id)).isEqualTo(before - 2);
        assertThat(service.markRead(id, ids)).isZero();
        assertThat(notices.findById(skipped).orElseThrow().isRead()).isFalse();
        assertThat(notices.findById(foreign).orElseThrow().isRead()).isFalse();
        assertThat(service.open(a, id)).isEqualTo("/tasks/123");
        assertThat(service.unreadCount(id)).isEqualTo(before - 2);
    }

    @Test
    void rejectsEmptyOrOversizedBatch() {
        var id = owner.getId();
        assertThatThrownBy(() -> service.markRead(id, List.of())).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.markRead(id, LongStream.rangeClosed(1, 9).boxed().toList()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void emptyLastPageReturnsToLastAvailablePage() {
        var ids = new ArrayList<Long>();
        for (int i = 0; i < 17; i++) ids.add(send(owner, "消息翻页验证", "消息 " + i, NotificationType.APPROVAL, false));
        var id = owner.getId();
        var last = service.page(id, false, null, "消息翻页验证", 2);
        assertThat(last).extracting(Notification::getId).containsExactly(ids.getFirst());
        service.markRead(id, List.of(ids.getFirst()));
        var remaining = service.page(id, false, null, "消息翻页验证", 2);
        assertThat(remaining.getNumber()).isEqualTo(1);
        assertThat(remaining.getTotalElements()).isEqualTo(16);
        assertThat(remaining).hasSize(8);
    }

    @Test
    void rendersEscapedMessagesAndPreservesFiltersOnPost(WebApplicationContext context) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var principal = new OaUserDetails(owner);
        var item = send(owner, "Schedule <b>确认</b>", "计划明细", NotificationType.SYSTEM, false);
        send(owner, "Schedule 已读", "计划明细", NotificationType.SYSTEM, true);
        send(other, "Schedule 他人", "计划明细", NotificationType.SYSTEM, false);
        var html = mvc.perform(get("/notifications").param("unreadOnly", "true").param("type", "SYSTEM")
                        .param("keyword", "Schedule").with(user(principal)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("&lt;b&gt;确认&lt;/b&gt;", "id=\"mailBatch\"", "id=\"mailSingle\"")
                .doesNotContain("<b>确认</b>", "Schedule 已读", "Schedule 他人");
        mvc.perform(post("/notifications/read").param("ids", item.toString()).param("state", "unread")
                        .param("type", "SYSTEM").param("keyword", "Schedule").param("page", "1")
                        .with(user(principal)).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/notifications?state=unread&type=SYSTEM&keyword=Schedule&page=1"));
        var empty = mvc.perform(get("/notifications").param("state", "unread").param("type", "SYSTEM")
                        .param("keyword", "Schedule").with(user(principal)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(empty).contains("没有符合条件的消息", "清除筛选").doesNotContain("id=\"mailBatch\"");
    }
}
