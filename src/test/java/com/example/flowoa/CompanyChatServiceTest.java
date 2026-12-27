package com.example.flowoa;

import static com.example.flowoa.service.ChatService.APPROVALS;
import static com.example.flowoa.service.ChatService.COMPANY;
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

import com.example.flowoa.domain.CompanyMessage;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.CompanyMessageRepository;
import com.example.flowoa.repository.CompanyReadCursorRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.service.ChatService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:company_messages;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@Transactional
class CompanyChatServiceTest {
    @Autowired private ChatService chat;
    @Autowired private CompanyMessageRepository messages;
    @Autowired private CompanyReadCursorRepository cursors;
    @Autowired private EmployeeRepository employees;

    private Employee employee(String name) {
        return employees.findByUsername(name).orElseThrow();
    }

    // 经理另有一条未读审批。群聊回执不能清掉这张待办，也不能改变私聊计数。
    private void assertManagerUnread(Long manager, long group, long direct) {
        var rooms = chat.sync(manager, null, 0).chats();
        assertThat(rooms.getFirst().peer().id()).isEqualTo(COMPANY);
        assertThat(rooms.getFirst().unread()).isEqualTo(group);
        assertThat(rooms).filteredOn(c -> c.peer().id() == APPROVALS)
                .extracting(ChatService.Conversation::unread).containsExactly(1L);
        assertThat(rooms.stream().filter(c -> c.peer().id() > 0).mapToLong(ChatService.Conversation::unread).sum())
                .isEqualTo(direct);
        assertThat(chat.unread(manager)).isEqualTo(group + direct + 1);
    }

    @Test
    void companyIsAlwaysFirstAndIndependentOfDirectHistory() {
        var sender = employee("zhangwei");
        var a = sender.getId();
        var b = employee("manager").getId();
        var c = employee("lina").getId();
        var empty = chat.sync(b, null, 0).chats().getFirst();
        assertThat(empty.peer().id()).isEqualTo(COMPANY);
        assertThat(empty.peer().name()).isEqualTo("全员群");
        assertThat(empty.peer().memberCount()).isEqualTo(employees.countByEnabledTrue());
        assertThat(empty.time()).isNull();
        assertThat(empty.unread()).isZero();

        long id = chat.send(a, COMPANY, "  项目安排  ", "group");
        chat.send(a, b, "个人安排", "private");
        var room = chat.sync(b, COMPANY, 0);
        assertThat(room.chats().getFirst().preview()).isEqualTo(sender.getFullName() + "：项目安排");
        assertThat(room.chats().getFirst().firstUnread()).isEqualTo(id);
        assertThat(room.batch().lines()).singleElement().satisfies(line -> {
            assertThat(line.senderName()).isEqualTo(sender.getFullName());
            assertThat(line.clientId()).isNull();
            assertThat(line.mine()).isFalse();
        });
        assertThat(chat.unread(a)).isZero();
        assertManagerUnread(b, 1, 1);
        assertThat(chat.unread(c)).isOne();
        assertThat(chat.search(c, COMPANY, "个人安排", Long.MAX_VALUE).lines()).isEmpty();
        assertThat(chat.search(b, a, "项目安排", Long.MAX_VALUE).lines()).isEmpty();
        chat.read(b, COMPANY, id);
        assertManagerUnread(b, 0, 1);
        assertThat(chat.sync(b, a, 0).seenThrough()).isZero();
        assertThat(chat.unread(c)).isOne();
        assertThat(chat.sync(a, COMPANY, id).readers()).containsExactly(new ChatService.Readers(id, id, 1));
    }

    @Test
    void sameMicrosecondUsesIdAndLateOrInvalidAcknowledgementsCannotClearNewerMessages() {
        var sender = employee("zhangwei");
        var a = sender.getId();
        var b = employee("manager").getId();
        var c = employee("lina").getId();
        var time = LocalDateTime.of(2090, 6, 30, 8, 30, 0, 123456000);
        messages.advanceClock(time);
        long first = chat.send(a, COMPANY, "第一条", "one");
        long second = chat.send(a, COMPANY, "第二条", "two");
        long own = chat.send(b, COMPANY, "我自己发的", "three");
        assertThat(messages.findById(second).orElseThrow().getSentAt()).isEqualTo(time);
        chat.read(b, COMPANY, Long.MAX_VALUE);
        chat.read(b, COMPANY, own);
        assertManagerUnread(b, 2, 0);
        chat.read(b, COMPANY, first);
        var partial = chat.sync(b, COMPANY, null, true);
        assertThat(partial.chats().getFirst().firstUnread()).isEqualTo(second);
        assertThat(partial.chats().getFirst().unread()).isOne();
        var cursor = cursors.findById(b).orElseThrow();
        assertThat(cursor.getMessageAt()).isEqualTo(time);
        assertThat(cursor.getReadAt()).isAfterOrEqualTo(time);
        chat.read(b, COMPANY, second);
        chat.read(b, COMPANY, first);
        chat.read(c, COMPANY, second);
        assertThat(chat.sync(b, COMPANY, 0).seenThrough()).isEqualTo(second);
        assertManagerUnread(b, 0, 0);
        assertThat(chat.unread(c)).isOne();
        assertThat(chat.sync(a, COMPANY, 0).readers()).containsExactly(new ChatService.Readers(first, second, 2));
        employee("manager").setEnabled(false);
        assertThat(chat.sync(a, COMPANY, 0).readers()).containsExactly(new ChatService.Readers(first, second, 1));
        assertThatThrownBy(() -> chat.send(b, COMPANY, "账号已停用", "disabled")).isInstanceOf(BusinessException.class);
    }

    @Test
    void oldHistoryIsSearchableButTheJoinBoundaryExcludesItFromBadgesAndReceipts() {
        var sender = employee("zhangwei");
        var reader = employee("lina");
        var b = reader.getId();
        long old = messages.save(new CompanyMessage(sender, "old", "此前的公告",
                reader.getCreatedAt().minusDays(1))).getId();
        assertThat(chat.unread(b)).isZero();
        assertThat(chat.search(b, COMPANY, "此前", Long.MAX_VALUE).lines()).hasSize(1);
        chat.read(b, COMPANY, old);
        assertThat(cursors.findById(b)).isEmpty();

        var ids = new ArrayList<Long>();
        for (int i = 0; i < 125; i++) ids.add(chat.send(sender.getId(), COMPANY, "安排 " + i, "join-" + i));
        var first = chat.sync(b, COMPANY, null, true);
        assertThat(first.chats().getFirst().firstUnread()).isEqualTo(ids.getFirst());
        assertThat(first.batch().more()).isTrue();
        assertThat(first.moreNew()).isTrue();
        assertThat(first.batch().lines()).extracting(ChatService.Line::id).containsExactlyElementsOf(ids.subList(0, 40));
        chat.read(b, COMPANY, ids.get(3));
        assertThat(chat.unread(b)).isEqualTo(121);
        assertThat(chat.sync(sender.getId(), COMPANY, 0).readers())
                .containsExactly(new ChatService.Readers(ids.getFirst(), ids.get(3), 1));
        var latest = chat.sync(b, COMPANY, 0);
        assertThat(latest.batch().lines()).extracting(ChatService.Line::id).containsExactlyElementsOf(ids.subList(85, 125));
        assertThat(latest.chats().getFirst().firstUnread()).isEqualTo(ids.get(4));
    }

    @Test
    void readersWithSameCursorButDifferentJoinDatesDoNotShareHistoricalReceipts() {
        var author = employee("zhangwei");
        var veteran = employee("manager");
        var newcomer = employee("lina");
        var prior = messages.save(new CompanyMessage(author, "before", "入职前",
                veteran.getCreatedAt())).getId();
        var first = messages.save(new CompanyMessage(author, "at", "入职时",
                newcomer.getCreatedAt())).getId();
        var last = messages.save(new CompanyMessage(author, "after", "入职后",
                newcomer.getCreatedAt().plusSeconds(1))).getId();

        assertThat(chat.unread(newcomer.getId())).isEqualTo(2);
        chat.read(veteran.getId(), COMPANY, last);
        chat.read(newcomer.getId(), COMPANY, last);
        assertThat(chat.sync(author.getId(), COMPANY, 0).readers()).containsExactly(
                new ChatService.Readers(prior, last, 1), new ChatService.Readers(first, last, 1));
    }

    @Test
    void resumeAndSearchPaginateWithoutMarkingMessagesRead() {
        var a = employee("zhangwei").getId();
        var b = employee("manager").getId();
        var ids = new ArrayList<Long>();
        for (int i = 0; i < 46; i++) ids.add(chat.send(a, COMPANY, "预算!%_Q " + i, "msg-" + i));
        chat.send(a, COMPANY, "预算!xyQ", "other");
        chat.read(b, COMPANY, ids.get(1));
        var open = chat.sync(b, COMPANY, null, true);
        assertThat(open.batch().lines()).extracting(ChatService.Line::id).containsExactlyElementsOf(ids.subList(2, 42));
        assertThat(open.batch().more() && open.moreNew()).isTrue();
        assertThat(chat.newer(b, COMPANY, ids.get(41)).lines()).hasSize(5);
        var matches = chat.search(b, COMPANY, "!%_q", Long.MAX_VALUE);
        assertThat(matches.lines()).hasSize(20);
        assertThat(matches.more()).isTrue();
        assertThat(matches.lines().getFirst().id()).isEqualTo(ids.getLast());
        var context = chat.context(b, COMPANY, ids.get(18));
        assertThat(context.older() && context.newer()).isTrue();
        assertThat(context.lines()).extracting(ChatService.Line::id).containsExactlyElementsOf(ids.subList(6, 31));
        assertManagerUnread(b, 45, 0);
        assertThatThrownBy(() -> chat.context(b, COMPANY, Long.MAX_VALUE)).isInstanceOf(BusinessException.class);
    }

    @Test
    @WithUserDetails("zhangwei")
    void readRequiresCsrfAndChangesOnlyTheCurrentUsersBadge(@Autowired WebApplicationContext context) throws Exception {
        var a = employee("zhangwei").getId();
        var b = employee("manager").getId();
        long id = chat.send(b, COMPANY, "全员消息", "post");
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/chat").param("peer", "0")).andExpect(status().isOk())
                .andExpect(jsonPath("$.batch.lines[0].body").value("全员消息"));
        mvc.perform(post("/api/chat/0/read").param("through", Long.toString(id))).andExpect(status().isForbidden());
        mvc.perform(get("/api/notifications/unread-count")).andExpect(jsonPath("$.chat").value(1));
        mvc.perform(post("/api/chat/0/read").with(csrf()).param("through", Long.toString(id)))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/notifications/unread-count")).andExpect(jsonPath("$.chat").value(0));
        assertThat(chat.sync(a, COMPANY, 0).seenThrough()).isEqualTo(id);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentFirstReadAndSendRetriesShareOneCursorAndOneMessage() throws Exception {
        var a = employee("zhangwei").getId();
        var b = employee("manager").getId();
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var sends = List.of(1, 2).stream().map(i -> pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return chat.send(a, COMPANY, "群消息", "retry");
            })).toList();
            long id = sends.getFirst().get(10, TimeUnit.SECONDS);
            assertThat(sends.getLast().get(10, TimeUnit.SECONDS)).isEqualTo(id);
            assertThatThrownBy(() -> chat.send(a, COMPANY, "不同消息", "retry")).isInstanceOf(BusinessException.class);
            long next = chat.send(a, COMPANY, "下一条", "next");
            var reads = List.of(id, next).stream().map(through -> pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                chat.read(b, COMPANY, through);
                return true;
            })).toList();
            for (var read : reads) read.get(10, TimeUnit.SECONDS);
            assertThat(cursors.count()).isOne();
            assertThat(chat.sync(b, COMPANY, 0).seenThrough()).isEqualTo(next);
            assertManagerUnread(b, 0, 0);
        } finally {
            cursors.deleteAllInBatch();
            messages.deleteAllInBatch();
        }
    }
}
