package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.DirectMessage;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.service.ChatService;
import jakarta.persistence.EntityManager;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:direct_messages;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@Transactional
class DirectMessageTests {
    @Autowired private ChatService chat;
    @Autowired private EmployeeRepository employees;

    private Long user(String name) {
        return employees.findByUsername(name).orElseThrow().getId();
    }

    @Test
    void summariesAndLinesDoNotHydrateEmployeesOrDepartments(@Autowired EntityManager em) {
        var actor = user("hr");
        var peer = user("manager");
        for (var account : List.of("admin", "manager", "finance", "lina")) {
            var sender = user(account);
            chat.send(sender, actor, "来自" + account, "direct-" + account);
            chat.send(sender, ChatService.COMPANY, "群聊" + account, "public-" + account);
        }
        chat.send(actor, peer, "回复", "response");
        em.flush();
        em.clear();

        var group = chat.sync(actor, ChatService.COMPANY, 0);
        assertThat(group.batch().lines()).hasSize(4);
        assertThat(group.chats()).hasSize(5);
        var reply = group.chats().get(1);
        assertThat(reply.peer().id()).isEqualTo(peer);
        assertThat(reply.peer().department()).isNotBlank();
        assertThat(reply.preview()).isEqualTo("我：回复");
        assertThat(reply.unread()).isOne();
        assertThat(chat.sync(actor, peer, 0).batch().lines()).hasSize(2);
        assertThat(em.unwrap(org.hibernate.Session.class).getStatistics().getEntityCount()).isZero();
    }

    @Test
    void equalTimestampsDoNotAcknowledgeLaterDirectMessages(@Autowired EntityManager em) {
        var a = user("zhangwei");
        var b = user("manager");
        var time = LocalDateTime.of(2090, 6, 30, 8, 30, 0, 123456000);
        long first = chat.send(a, b, "第一条", "same-time-1");
        em.find(DirectMessage.class, first).setSentAt(time);
        long second = chat.send(a, b, "第二条", "same-time-2");
        chat.read(b, a, first);
        em.flush();
        em.clear();
        assertThat(em.find(DirectMessage.class, first).getReadAt()).isAfterOrEqualTo(time);
        assertThat(em.find(DirectMessage.class, second).getSentAt()).isEqualTo(time);
        assertThat(em.find(DirectMessage.class, second).getReadAt()).isNull();
        assertThat(chat.sync(a, b, 0).readThrough()).isEqualTo(first);
    }

    @Test
    void emptyConversationResumesAllPagesAndSharesReadPositionAcrossSessions() {
        var a = user("zhangwei");
        var b = user("manager");
        assertThat(chat.sync(b, a, null, true).batch().lines()).isEmpty();
        var ids = new ArrayList<Long>();
        for (int i = 0; i < 87; i++) ids.add(chat.send(a, b, "离线期间 " + i, "offline-" + i));
        var loaded = new ArrayList<Long>();
        long after = 0;
        for (int i = 0; i < 3; i++) {
            var sync = chat.sync(b, a, after, true);
            assertThat(sync.moreNew()).isEqualTo(i < 2);
            sync.batch().lines().forEach(m -> loaded.add(m.id()));
            after = loaded.getLast();
        }
        assertThat(loaded).containsExactlyElementsOf(ids);
        assertThat(chat.sync(b, a, after, true).batch().lines()).isEmpty();
        long unrelated = chat.send(user("lina"), b, "其他会话", "other");
        chat.read(b, a, unrelated);
        assertThat(chat.sync(b, a, after, true).seenThrough()).isZero();
        chat.read(b, a, ids.get(3));
        chat.read(b, a, ids.get(1));
        var opened = chat.sync(b, a, null, true);
        assertThat(opened.seenThrough()).isEqualTo(ids.get(3));
        assertThat(opened.batch().lines().getFirst().id()).isEqualTo(ids.get(4));
        assertThat(opened.batch().more()).isTrue();
        assertThat(opened.moreNew()).isTrue();
        assertThat(chat.sync(a, b, after, true).readThrough()).isEqualTo(ids.get(3));
    }

    @Test
    void searchMatchesLiteralCharactersAndContextNeverEscapesTheSelectedPair() {
        var a = user("zhangwei");
        var b = user("manager");
        var other = user("lina");
        var ids = new ArrayList<Long>();
        for (int i = 0; i < 28; i++) ids.add(chat.send(a, b, "采购!%_Abc " + i, "find-" + i));
        chat.send(b, a, "采购!XYAbc", "ordinary");
        long foreign = chat.send(other, a, "采购!%_Abc 其他会话", "foreign");
        var first = chat.search(a, b, "!%_abc", Long.MAX_VALUE);
        assertThat(first.lines()).hasSize(20);
        assertThat(first.more()).isTrue();
        assertThat(first.lines().getFirst().clientId()).isEqualTo("find-27");
        var second = chat.search(a, b, "!%_abc", first.lines().getLast().id());
        assertThat(second.lines()).extracting(ChatService.Line::id).containsExactlyElementsOf(ids.subList(0, 8).reversed());
        assertThat(second.more()).isFalse();
        var context = chat.context(b, a, ids.get(14));
        assertThat(context.lines()).extracting(ChatService.Line::id).containsExactlyElementsOf(ids.subList(2, 27));
        assertThat(context.lines()).allMatch(line -> line.clientId() == null);
        assertThat(context.older() && context.newer()).isTrue();
        assertThat(chat.sync(a, b, 0).readThrough()).isZero();
        assertThatThrownBy(() -> chat.context(a, b, foreign)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> chat.context(user("admin"), a, foreign)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> chat.search(a, b, " ", Long.MAX_VALUE)).isInstanceOf(BusinessException.class);
    }

    @Test
    @WithUserDetails("zhangwei")
    void searchAndDeepLinksRespectSessionAndCsrf(@Autowired WebApplicationContext context) throws Exception {
        var a = user("zhangwei");
        var b = user("manager");
        long id = chat.send(b, a, "会议结论 <b>原文</b>", "received");
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var page = mvc.perform(get("/chat/" + b).param("messageId", Long.toString(id)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("查找记录", "回到最新").doesNotContain("会议结论");
        mvc.perform(post("/api/chat/" + b + "/search").param("q", "结论")).andExpect(status().isForbidden());
        mvc.perform(post("/api/chat/" + b + "/search").with(csrf()).param("q", "结论"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lines[0].body").value("会议结论 <b>原文</b>"));
        mvc.perform(get("/api/chat/" + b + "/context").param("messageId", Long.toString(id)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lines[0].id").value(id));
        mvc.perform(get("/api/chat/" + user("lina") + "/context").param("messageId", Long.toString(id)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/chat").param("peer", b.toString()).param("resume", "true").param("after", "0"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.batch.lines[0].id").value(id));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void simultaneousRetriesShareOnePersistedMessage() throws Exception {
        var sender = user("finance");
        var recipient = user("hr");
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var requests = List.of(1, 2).stream().map(i -> pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return chat.send(sender, recipient, "请核对", "retry");
            })).toList();
            long id = requests.getFirst().get(10, TimeUnit.SECONDS);
            assertThat(requests.getLast().get(10, TimeUnit.SECONDS)).isEqualTo(id);
            assertThat(chat.sync(recipient, sender, 0).batch().lines()).extracting(ChatService.Line::id)
                    .containsExactly(id);
            assertThatThrownBy(() -> chat.send(sender, recipient, "不同消息", "retry")).isInstanceOf(BusinessException.class);
        }
    }
}
