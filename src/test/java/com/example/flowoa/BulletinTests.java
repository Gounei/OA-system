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

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.dto.BulletinForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.BulletinRecipientRepository;
import com.example.flowoa.repository.BulletinRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.NotificationRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.AuditService;
import com.example.flowoa.service.BulletinService;
import com.example.flowoa.service.NotificationService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:bulletins;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@Transactional
class BulletinTests {
    @Autowired private BulletinService service;
    @Autowired private BulletinRepository bulletins;
    @Autowired private BulletinRecipientRepository recipients;
    @Autowired private EmployeeRepository employees;
    @Autowired private NotificationService notices;
    @Autowired private AuditService audit;

    private Employee person(String login) {
        return employees.findByUsername(login).orElseThrow();
    }

    private Long id(String login) { return person(login).getId(); }

    private BulletinForm form() {
        var f = new BulletinForm();
        f.setSubmissionId(UUID.randomUUID());
        f.setTitle("差旅费用管理制度");
        f.setKind("POLICY");
        f.setContent("第一条\n请保留纸质票据。");
        f.setSignatureRequired(true);
        var department = person("zhangwei").getDepartment();
        f.setDepartments(List.of(department.getId() + "/" + department.getRevision()));
        return f;
    }

    private BulletinService.Inbox received(Long employee, String state) {
        return service.inbox(employee, "received", "POLICY", state, "差旅费用", 0);
    }

    @Test
    void notificationReadAndArticleReadCannotReplaceAnExplicitSignature() {
        var author = id("hr");
        var reader = id("zhangwei");
        var id = service.publish(author, form());
        assertThat(notices.page(reader, false, 0)).anyMatch(n -> ("/bulletins/" + id).equals(n.getLink()));
        notices.markAllRead(reader);
        notices.clearRead(reader);
        assertThat(received(reader, "unread").rows()).hasSize(1);
        assertThatThrownBy(() -> service.sign(reader, id, 0)).hasMessageContaining("阅读");
        var open = service.detail(reader, id, "all", 0);
        assertThat(open.progress()).isNull();
        assertThat(open.recipient().getReadAt()).isNotNull();
        assertThat(open.recipient().getSignedAt()).isNull();
        assertThat(received(reader, "unread").rows()).isEmpty();
        assertThat(received(reader, "pending").rows()).hasSize(1);
        assertThatThrownBy(() -> service.sign(reader, id, 1)).hasMessageContaining("过期");
        service.sign(reader, id, 0);
        var when = open.recipient().getSignedAt();
        service.sign(reader, id, 0);
        assertThat(open.recipient().getSignedAt()).isEqualTo(when);
        assertThat(received(reader, "pending").rows()).isEmpty();
        assertThat(received(reader, "signed").rows()).hasSize(1);
        var progress = service.detail(author, id, "signed", 0);
        assertThat(progress.progress().getSigned()).isOne();
        assertThat(progress.progress().getSeen()).isOne();
        assertThat(progress.people()).hasSize(1);
        assertThat(audit.search("差旅费用", "签收制度", 0)).hasSize(1);
    }

    @Test
    void transfersDoNotGrantOrRemoveAccessAndUnrelatedAdminsCannotReadPrivatePosts() {
        var reader = person("zhangwei");
        var newcomer = person("lina");
        var department = reader.getDepartment();
        var id = service.publish(id("hr"), form());
        reader.setDepartment(newcomer.getDepartment());
        newcomer.setDepartment(department);
        employees.flush();
        assertThat(service.detail(reader.getId(), id, "all", 0).recipient().getDepartmentName()).isEqualTo(department.getName());
        assertThat(received(newcomer.getId(), "all").rows()).isEmpty();
        for (var username : List.of("lina", "admin", "hr2")) {
            var other = id(username);
            assertThatThrownBy(() -> service.detail(other, id, "all", 0)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.sign(other, id, 0)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.withdraw(other, id, 0, "更正")).isInstanceOf(AccessDeniedException.class);
        }
        reader.setEnabled(false);
        assertThatThrownBy(() -> service.detail(reader.getId(), id, "all", 0)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void withdrawnContentLeavesTheInboxButEvidenceAndAuditRemain() {
        var publisher = id("admin");
        var reader = id("zhangwei");
        var id = service.publish(publisher, form());
        service.detail(reader, id, "all", 0);
        service.sign(reader, id, 0);
        assertThatThrownBy(() -> service.withdraw(publisher, id, 1, "需勘误")).hasMessageContaining("过期");
        assertThatThrownBy(() -> service.withdraw(publisher, id, 0, " ")).hasMessageContaining("原因");
        service.withdraw(publisher, id, 0, "需勘误");
        assertThat(received(reader, "all").rows()).isEmpty();
        assertThatThrownBy(() -> service.detail(reader, id, "all", 0)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.sign(id("manager"), id, 0)).hasMessageContaining("撤回");
        assertThatThrownBy(() -> service.withdraw(publisher, id, 0, "重复撤回")).hasMessageContaining("撤回");
        var record = service.detail(publisher, id, "signed", 0);
        assertThat(record.bulletin().getWithdrawalReason()).isEqualTo("需勘误");
        assertThat(record.people()).hasSize(1);
        assertThat(service.inbox(publisher, "sent", "all", "withdrawn", "差旅费用", 0).rows()).hasSize(1);
        assertThat(notices.page(reader, true, 0)).anyMatch(n -> n.getContent().contains("需勘误"));
        assertThat(audit.search("差旅费用", "撤回制度", 0)).hasSize(1);
    }

    @Test
    void staleDepartmentsDuplicateSubmissionsAndNonPublisherAreRejected() {
        var actor = id("admin");
        var f = form();
        assertThatThrownBy(() -> service.publish(id("finance"), f)).isInstanceOf(AccessDeniedException.class);
        f.setDepartments(List.of());
        assertThatThrownBy(() -> service.publish(actor, f)).hasMessageContaining("选择");
        f.setDepartments(List.of("1/99999"));
        assertThatThrownBy(() -> service.publish(actor, f)).hasMessageContaining("已变更");
        f.setScope("all");
        f.setSignatureRequired(false);
        var id = service.publish(actor, f);
        assertThat(recipients.progress(id).getTotal()).isEqualTo(employees.countByEnabledTrue());
        assertThatThrownBy(() -> service.publish(actor, f)).hasMessageContaining("已经发布");
        assertThatThrownBy(() -> service.sign(id("lina"), id, 0)).hasMessageContaining("无需签收");
    }

    @Test
    void everyoneReceivesOneNoticeFromTheFrozenSnapshot(@Autowired EntityManager em,
                                                       @Autowired NotificationRepository messages) {
        var publisher = person("hr");
        var reader = person("zhangwei");
        var disabled = person("lina");
        disabled.setEnabled(false);
        var expected = employees.findAll().stream().filter(Employee::isEnabled).map(Employee::getId).toList();
        String author = publisher.getFullName();
        String recipient = reader.getFullName();
        String department = reader.getDepartment().getName();
        var form = form();
        form.setScope("all");
        var id = service.publish(publisher.getId(), form);
        assertThat(recipients.progress(id).getTotal()).isEqualTo(expected.size());
        assertThat(notices.page(reader.getId(), true, 0)).anyMatch(n -> ("/bulletins/" + id).equals(n.getLink()));

        publisher.setFullName("新署名");
        reader.setFullName("新姓名");
        reader.setDepartment(disabled.getDepartment());
        disabled.setEnabled(true);
        em.flush();
        em.clear();

        var original = bulletins.findById(id).orElseThrow();
        assertThat(original.getPublisherName()).isEqualTo(author);
        var snapshot = recipients.lock(id, reader.getId()).orElseThrow();
        assertThat(snapshot.getEmployeeName()).isEqualTo(recipient);
        assertThat(snapshot.getDepartmentName()).isEqualTo(department);
        assertThat(recipients.lock(id, disabled.getId())).isEmpty();
        var sent = messages.findByLinkAndType("/bulletins/" + id, NotificationType.SYSTEM);
        assertThat(sent).extracting(n -> n.getRecipient().getId()).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(sent).allSatisfy(n -> {
            assertThat(n.getSourceType()).isEqualTo("BULLETIN");
            assertThat(n.getSourceId()).isEqualTo(id);
            assertThat(n.getCreatedAt()).isEqualTo(original.getPublishedAt());
            assertThat(n.getTitle()).isEqualTo("制度 · " + original.getTitle());
            assertThat(n.getContent()).contains(author);
            assertThat(n.isRead()).isFalse();
        });
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void rollbackRemovesOriginalSnapshotAndNotices(@Autowired TransactionTemplate transactions,
                                                    @Autowired NotificationRepository messages) {
        var id = transactions.execute(status -> {
            var form = form();
            form.setScope("all");
            Long published = service.publish(id("admin"), form);
            assertThat(messages.findByLinkAndType("/bulletins/" + published, NotificationType.SYSTEM)).isNotEmpty();
            status.setRollbackOnly();
            return published;
        });
        assertThat(bulletins.existsById(id)).isFalse();
        assertThat(recipients.progress(id).getTotal()).isZero();
        assertThat(messages.findByLinkAndType("/bulletins/" + id, NotificationType.SYSTEM)).isEmpty();
    }

    @Test
    void paginatedListsRestrictByScopeAndEscapeSqlWildcards() {
        var author = id("admin");
        var reader = id("zhangwei");
        for (int i = 0; i < 11; i++) {
            var f = form();
            f.setTitle("发布清单" + (i == 0 ? "50%_!" : i));
            service.publish(author, f);
        }
        var first = service.inbox(reader, "received", "all", "pending", "发布清单", 0).rows();
        var next = service.inbox(reader, "received", "all", "pending", "发布清单", 1).rows();
        assertThat(first).hasSize(10);
        assertThat(next).hasSize(1);
        assertThat(first).extracting(BulletinRepository.Row::getId).doesNotContain(next.getContent().getFirst().getId());
        assertThat(service.inbox(reader, "received", "all", "pending", "%_!", 0).rows()).hasSize(1);
        assertThat(service.inbox(author, "sent", "POLICY", "active", "发布清单", 0).rows()).hasSize(10);
    }

    @Test
    void publisherAndRecipientPagesAreAuthorizedAndEscapeBodyText(@Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var hr = user(new OaUserDetails(person("hr")));
        var reader = user(new OaUserDetails(person("zhangwei")));
        mvc.perform(get("/bulletins/new").with(reader)).andExpect(status().isForbidden());
        mvc.perform(post("/bulletins").with(reader).with(csrf())).andExpect(status().isForbidden());
        var page = mvc.perform(get("/bulletins/new").with(hr)).andExpect(status().isOk()).andReturn();
        var f = (BulletinForm) page.getModelAndView().getModel().get("form");
        var result = mvc.perform(post("/bulletins").with(hr).with(csrf()).param("kind", "NOTICE")
                        .param("submissionId", f.getSubmissionId().toString()).param("scope", "all")
                        .param("title", "搬迁通知").param("signatureRequired", "true").param("content", "<script>block()</script>"))
                .andExpect(status().is3xxRedirection()).andReturn();
        assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("/notifications?scope=sent");
        var published = service.inbox(id("hr"), "sent", "NOTICE", "active", "搬迁通知", 0);
        var path = "/bulletins/" + published.rows().getContent().getFirst().getId();
        mvc.perform(get("/bulletins").with(reader)).andExpect(redirectedUrl("/notifications?scope=received"));
        mvc.perform(get("/bulletins").with(hr).param("scope", "sent").param("kind", "NOTICE")
                        .param("state", "active").param("page", "1").param("returnUrl", "//example.org"))
                .andExpect(redirectedUrl("/notifications?scope=sent&kind=NOTICE&state=active&page=1"));
        mvc.perform(get("/notifications").param("scope", "sent").with(reader)).andExpect(status().isForbidden());
        String list = mvc.perform(get("/notifications").param("scope", "received").with(reader)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(list).contains("搬迁通知", path, "待签收", "阅读并签收", "通知中心", "noticeReader")
                .doesNotContain("我发布的", "id=\"mailBatch\"", "/bulletins/new", "全部标为已读");
        var sent = mvc.perform(get("/notifications").param("scope", "sent").with(hr))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(sent).contains("我发布的", "/bulletins/new", "搬迁通知", "查看签收").doesNotContain("id=\"mailBatch\"");
        String view = mvc.perform(get(path).with(reader)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(view).contains("&lt;script&gt;", "确认签收").doesNotContain("<script>block()", "接收进度");
        mvc.perform(post(path + "/sign").with(reader).with(csrf()).param("revision", "0")).andExpect(redirectedUrl(path));
        String signers = mvc.perform(get(path).with(hr).param("state", "signed")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(signers).contains("接收进度", "张伟", "撤回发布");
        mvc.perform(post(path + "/withdraw").with(hr).with(csrf()).param("revision", "0").param("reason", "更正"))
                .andExpect(redirectedUrl(path));
        mvc.perform(get(path).with(reader)).andExpect(status().isForbidden());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentPublicationOfTheSameFormCreatesOnlyOneSnapshot() throws Exception {
        var f = form();
        f.setTitle("并发发布校验");
        var actor = id("hr");
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var writes = List.of(1, 2).stream().map(index -> pool.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                try {
                    service.publish(actor, f);
                    return "已发布";
                } catch (BusinessException ex) {
                    return ex.getMessage();
                }
            })).toList();
            assertThat(List.of(writes.getFirst().get(10, TimeUnit.SECONDS), writes.getLast().get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("已发布", "这份内容已经发布，请在「我发布的」中查看");
        }
        assertThat(service.inbox(actor, "sent", "POLICY", "active", "并发发布", 0).rows()).hasSize(1);
    }

    @Test
    void oneInboxKeepsReceiptsSeparateFromMessageFlags(@Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var reader = user(new OaUserDetails(person("zhangwei")));
        Long employee = id("zhangwei");
        var id = service.publish(id("hr"), form());
        var home = mvc.perform(get("/dashboard").with(reader)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(home).contains("待签收", "aria-label=\"通知中心\"")
                .doesNotContain("desk-bulletins", "href=\"/bulletins\"", "公告与制度</span>");
        var inbox = mvc.perform(get("/notifications").with(reader).param("keyword", "差旅费用"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(inbox).contains("阅读并签收", "href=\"/bulletins/" + id + "\"", "差旅费用管理制度",
                "id=\"mailBatch\"").doesNotContain("制度 · 差旅费用管理制度");
        assertThat(received(employee, "unread").rows()).hasSize(1);
        notices.markAllRead(employee);
        notices.clearRead(employee);
        var archive = mvc.perform(get("/notifications").with(reader).param("scope", "received")
                        .param("state", "pending").param("kind", "POLICY").param("keyword", "差旅费用"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(archive).contains("差旅费用管理制度", "阅读并签收").doesNotContain("id=\"mailBatch\"");
        assertThat(received(employee, "unread").rows()).hasSize(1);
        service.detail(employee, id, "all", 0);
        service.sign(employee, id, 0);
        var signed = mvc.perform(get("/notifications").with(reader).param("scope", "received").param("state", "signed"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(signed).contains("差旅费用管理制度", " · 已签收", "查看原文").doesNotContain("阅读并签收");
        var hidden = mvc.perform(get("/notifications").with(user(new OaUserDetails(person("lina"))))
                        .param("scope", "received").param("keyword", "差旅费用"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(hidden).doesNotContain("差旅费用管理制度");
    }
}
