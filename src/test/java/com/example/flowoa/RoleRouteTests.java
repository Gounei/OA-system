package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import com.example.flowoa.domain.*;
import com.example.flowoa.repository.*;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.DelegationService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 以运行时 MVC 映射为准，新增接口却没有五个角色的对应断言时失败。
 * 仅操作临时库，邮件关闭时要求 503。真实邮件及 OIDC 另由独立的浏览器用例覆盖。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:route-matrix;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "oa.mail.enabled=false", "oa.mail.auto-start=false", "oa.sso.enabled=false"
})
@ActiveProfiles("test")
class RoleRouteTests {
    @Autowired WebApplicationContext context;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;
    @Autowired EmployeeRepository employees;
    @Autowired ApplicationFileRepository files;
    @Autowired ApplicationDraftRepository drafts;
    @Autowired ApplicationCopyRepository copies;
    @Autowired ApprovalTaskRepository votes;
    @Autowired ApprovalApplicationRepository applications;
    @Autowired PartnerContactRepository contacts;
    @Autowired MeetingRoomRepository rooms;
    @Autowired CalendarEventRepository events;
    @Autowired NotificationRepository notifications;
    @Autowired BulletinRepository bulletins;
    @Autowired DelegationService delegations;
    @Autowired WorkTaskRepository tasks;
    @Autowired ObjectMapper json;
    private MockMvc mvc;
    private final List<String> report = new ArrayList<>();
    private final Map<String, Set<String>> covered = new TreeMap<>();
    private final List<Route> routes = new ArrayList<>();
    private final LocalDate future = LocalDate.now().plusYears(1).withDayOfMonth(3);
    private static final List<String> ACCOUNTS = List.of("admin", "hr", "manager", "finance", "zhangwei");
    private static final String OUTSIDE = "99999990";
    private OaUserDetails actor;

    private record Route(String method, PathPattern pattern, String condition) {
        String key() { return method + " " + pattern.getPatternString() + condition; }
    }

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            if (!handler.getBeanType().getName().startsWith("com.example.flowoa.")) return;
            for (var method : info.getMethodsCondition().getMethods()) {
                for (String path : info.getPatternValues()) {
                    var args = info.getParamsCondition().getExpressions();
                    var condition = args.isEmpty() ? "" : "?" + args.iterator().next();
                    routes.add(new Route(method.name(), PathPatternParser.defaultInstance.parse(path), condition));
                }
            }
        });
        routes.sort(Comparator.comparing(Route::pattern, PathPattern.SPECIFICITY_COMPARATOR)
                .thenComparing(r -> r.condition.isEmpty()));
        report.add("role\tmapping\tstatus\texpectation");
    }

    private OaUserDetails account(String name) {
        return new OaUserDetails(employees.findByUsername(name).orElseThrow());
    }

    private static String uuid() { return UUID.randomUUID().toString(); }

    @Test
    void runEveryMappingForEachRoleAndCheckGuestAndCsrfBoundaries() throws Exception {
        try {
            for (var route : routes) {
                String example = route.pattern.getPatternString().replaceAll("\\{[^}]+}", "1") + route.condition;
                var method = HttpMethod.valueOf(route.method);
                boolean write = !method.equals(HttpMethod.GET);
                boolean publicPage = Set.of("/login", "/403", "/login/sso-status").contains(example);
                var guest = mvc.perform(request(method, example).with(csrf())).andReturn().getResponse();
                int expected = example.equals("/403") ? 403 : publicPage ? 200 : 302;
                assertThat(guest.getStatus()).as("guest " + route.key()).isEqualTo(expected);
                if (!publicPage) assertThat(guest.getRedirectedUrl()).endsWith("/login");
                report.add("GUEST\t" + route.key() + "\t" + guest.getStatus() + "\t" + (publicPage ? "PUBLIC" : "LOGIN"));
                if (write) {
                    var rejected = mvc.perform(request(method, example).with(user(account("admin")))).andReturn();
                    assertThat(rejected.getResponse().getStatus()).as("csrf " + route.key()).isEqualTo(403);
                    report.add("NO_CSRF\t" + route.key() + "\t403\tREJECTED");
                }
            }
            for (var name : ACCOUNTS) {
                actor = account(name);
                navigation();
                messaging();
                work();
                events();
                contacts();
                requests();
                organization();
                publications();
                mailOffline();
                getPage("/profile");
                expect(post("/profile/password").param("currentPassword", "wrong")
                        .param("newPassword", "Example671!").param("confirmPassword", "Example671!"), 200, "VALIDATION");
            }
            approvalChain();
            var missing = new ArrayList<String>();
            for (var role : Role.values()) {
                for (var route : routes) {
                    if (!covered.getOrDefault(role.name(), Set.of()).contains(route.key())) missing.add(role + " " + route.key());
                }
            }
            assertThat(missing).as("缺少角色和路由对应的请求").isEmpty();
        } finally {
            Files.write(Path.of("target/role-routes.tsv"), report);
        }
    }

    private MvcResult expect(MockHttpServletRequestBuilder request, int expected, String reason) throws Exception {
        var result = mvc.perform(request.with(user(actor)).with(csrf())).andReturn();
        var req = result.getRequest();
        var path = PathContainer.parsePath(req.getRequestURI());
        var route = routes.stream().filter(r -> r.method.equals(req.getMethod()) && r.pattern.matches(path)
                && (r.condition.isEmpty() || r.condition.equals("?" + req.getQueryString()))).findFirst().orElseThrow();
        String role = actor.getRole().name();
        var response = result.getResponse();
        report.add(role + "\t" + route.key() + "\t" + response.getStatus() + "\t" + reason);
        assertThat(response.getStatus()).as("%s %s %s %s -> %s %s", role, req.getMethod(), req.getRequestURI(),
                reason, response.getRedirectedUrl(), result.getModelAndView() != null ? result.getModelAndView().getModel().get("formError") : result.getResolvedException()).isEqualTo(expected);
        if (expected == 302) {
            assertThat(response.getRedirectedUrl()).doesNotContain("/login");
            if (reason.equals("SAVED")) {
                assertThat(result.getFlashMap().get("error")).isNull();
                assertThat(response.getRedirectedUrl()).isNotEqualTo("/dashboard");
            }
        }
        covered.computeIfAbsent(role, key -> new HashSet<>()).add(route.key());
        return result;
    }

    private MvcResult getPage(String url) throws Exception { return expect(get(url), 200, "VIEW"); }
    private void denied(MockHttpServletRequestBuilder req) throws Exception { expect(req, 403, "FORBIDDEN"); }
    private String save(MockHttpServletRequestBuilder req) throws Exception {
        return expect(req, 302, "SAVED").getResponse().getRedirectedUrl();
    }

    private void navigation() throws Exception {
        for (String path : List.of("/", "/login", "/index", "/bulletins")) expect(get(path), 302, "REDIRECT");
        for (String path : List.of("/dashboard", "/dashboard/queue?queueKind=task", "/apps", "/search?q=审批",
                "/todos", "/tasks", "/tasks/new", "/calendar", "/calendar/new", "/calendar/new?meeting=true",
                "/calendar/invitations", "/calendar/day?date=" + future, "/api/calendar/check?start=" + future + "&end=" + future,
                "/api/people", "/api/people?q=张&page=1", "/contacts", "/contacts?group=upstream",
                "/contacts?group=downstream", "/contacts/new", "/applications", "/applications/ledger",
                "/applications/ledger?seal=true", "/applications/new", "/applications/drafts", "/approvals",
                "/approvals/history", "/copies", "/chat", "/chat/company", "/chat/approvals", "/chat/10", "/notifications",
                "/notifications?scope=received&state=unread", "/api/notifications/unread-count?dashboard=true",
                "/login/sso-status", "/mail")) getPage(path);
        denied(get("/403"));
        denied(post("/403"));
        denied(delete("/403"));
        expect(get("/api/people?page=-1"), 400, "VALIDATION");
        save(post("/apps/favorites").param("path", "/calendar").param("pinned", "true"));
        save(post("/apps/favorites").param("path", "/calendar").param("pinned", "false"));
    }

    private void messaging() throws Exception {
        getPage("/api/chat?peer=10");
        getPage("/api/chat/approvals/cards?ids=1");
        assertThat(getPage("/api/chat/updates").getRequest().isAsyncStarted()).isTrue();
        for (String peer : List.of("10", "0")) {
            var path = "/api/chat/" + peer;
            String body = "测试消息" + actor.getId();
            String id = uuid();
            var sent = expect(post(path + "/send").param("clientId", id).param("body", body), 200, "SENT");
            var message = json.readTree(sent.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).get("id").asText();
            assertThat(getPage(path + "/context?messageId=" + message).getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).contains(body);
            getPage(path + "/newer?after=" + message);
            getPage(path + "/history?before=" + message);
            expect(post(path + "/search").param("q", body), 200, "SEARCH");
            expect(post(path + "/read").param("through", message), 204, "READ");
        }
    }

    private void work() throws Exception {
        String url = save(post("/tasks").param("assigneeId", "" + actor.getId()).param("title", "角色核验任务")
                .param("clientId", uuid()).param("dueDate", future.toString()).param("dueTime", "16:30"));
        getPage(url);
        Long id = Long.valueOf(url.substring(url.lastIndexOf('/') + 1));
        save(post(url).param("operation", "comment").param("revision", "" + tasks.findById(id).orElseThrow().getRevision())
                .param("note", "完成核验"));
        var current = tasks.findById(id).orElseThrow();
        save(post("/todos/task/" + id).param("operation", "complete").param("revision", "" + current.getRevision()));
        assertThat(tasks.findById(id).orElseThrow().isActive()).isFalse();
    }

    private String revision(String event) {
        return "" + events.findById(Long.valueOf(event.substring(event.lastIndexOf('/') + 1))).orElseThrow().getRevision();
    }

    private MockHttpServletRequestBuilder meeting(String url) {
        String day = future.plusDays(actor.getId()).toString();
        return post(url).param("meeting", "true").param("title", "角色验证会议").param("location", "线上")
                .param("startDate", day).param("endDate", day).param("startTime", "09:00").param("endTime", "10:00")
                .param("inviteParticipants", "true").param("guestIds", "10");
    }

    private void events() throws Exception {
        expect(meeting("/calendar/availability"), 200, "CHECK");
        var proposed = expect(meeting("/calendar/suggestions"), 200, "CHECK");
        assertThat(proposed.getResponse().getContentAsString()).contains("options").doesNotContain("title", "guestIds");
        var url = save(meeting("/calendar/events"));
        getPage(url);
        getPage(url + "/edit");
        save(meeting(url).param("revision", revision(url)));
        Long id = Long.valueOf(url.substring(url.lastIndexOf('/') + 1));
        var revision = "" + events.findById(id).orElseThrow().getRevision();
        getPage(url + "/minutes");
        save(post(url + "/minutes").param("eventRevision", revision).param("editVersion", "0")
                .param("action", "publish").param("content", "确认会议结论，给部门分派任务。"));
        var original = actor;
        actor = account("lina");
        save(post(url + "/reply").param("revision", revision).param("response", "ACCEPTED"));
        actor = original;
        actor = account("lina");
        var fromGuest = meeting("/calendar/events");
        fromGuest.with(r -> { r.setParameter("guestIds", original.getId().toString()); return r; });
        String invited = save(fromGuest);
        actor = original;
        save(post(invited + "/reply").param("revision", revision(invited)).param("response", "DECLINED"));
        actor = account("lina");
        save(post(invited + "/cancel").param("revision", revision(invited)));
        actor = original;
        save(post(url + "/cancel").param("revision", revision(url)));
    }

    private MockHttpServletRequestBuilder partner(String url, String company) {
        return post(url).param("direction", "upstream").param("company", company)
                .param("name", "金经理").param("phone", "13500000000").param("visibility", "PRIVATE");
    }

    private void contacts() throws Exception {
        String company = "供应商-" + actor.getId();
        save(partner("/contacts", company));
        var contact = contacts.findAll().stream().filter(c -> company.equals(c.getCompany())).findFirst().orElseThrow();
        String path = "/contacts/" + contact.getId();
        getPage(path + "/edit");
        save(partner(path, company + "总部").param("revision", "0"));
        save(post(path + "/archive").param("archived", "true").param("revision", "1"));
        assertThat(contacts.findById(contact.getId()).orElseThrow().isArchived()).isTrue();
    }

    private MockHttpServletRequestBuilder application(String url, ApplicationType type, String key) {
        var request = multipart(url).file(new MockMultipartFile("files", "demo.pdf", "application/pdf",
                        "%PDF-1.5\n%%EOF".getBytes()))
                .param("title", "角色测试" + type.getLabel()).param("reason", "核验跨角色的提交和查看范围")
                .param("type", type.name()).param("submissionId", key).param("priority", "NORMAL");
        if (type.requiresAmount()) request.param("details.lines[0].item", "纸张")
                .param("details.lines[0].price", "80").param("details.lines[0].quantity", "1").param("amount", "80");
        if (type == ApplicationType.SEAL) request.param("details.category", "合同章")
                .param("details.copies", "1").param("details.document", "V1");
        if (type.requiresPeriod()) request.param("startDate", future.toString()).param("endDate", future.toString());
        return request;
    }

    private long pending(long id) {
        return votes.findByApplicationIdOrderByStepOrderAsc(id).stream()
                .filter(t -> t.getStatus() == TaskStatus.PENDING).findFirst().orElseThrow().getId();
    }

    private long submit(ApplicationType type) throws Exception {
        String url = "/applications/new/" + type.getSlug();
        var target = type == ApplicationType.ROOM
                ? save(meeting("/calendar/events").param("roomId", "1").param("submissionId", uuid()))
                : save(application(url, type, uuid()));
        return Long.parseLong(target.substring(target.lastIndexOf('/') + 1));
    }

    private void requests() throws Exception {
        String key = uuid();
        save(application("/applications/drafts", ApplicationType.LEAVE, key));
        String draft = "/applications/drafts/" + key;
        getPage(draft);
        var attachment = files.findAllByOwnerIdAndDraftKeyOrderById(actor.getId(), key).getFirst().getId();
        getPage(draft + "/files/" + attachment);
        var version = drafts.findByOwnerIdAndDraftKey(actor.getId(), key).orElseThrow().getVersion();
        save(post(draft + "/delete").param("version", version.toString()));
        expect(post("/applications/new").param("type", "EXPENSE"), 200, "VALIDATION");
        for (var type : ApplicationType.values()) {
            getPage("/applications/new/" + type.getSlug());
            long id = submit(type);
            String path = "/applications/" + id;
            getPage(path);
            var attachments = files.findAllByApplicationIdOrderById(id);
            if (type == ApplicationType.ROOM) assertThat(attachments).isEmpty();
            else getPage(path + "/files/" + attachments.getFirst().getId());
            long task = pending(id);
            denied(get(path + "/preview?taskId=" + task));
            save(post(path + "/remind").param("taskId", "" + task));
            save(post(path + "/copies").param("ccIds", "10"));
            var other = actor;
            actor = account("lina");
            getPage("/copies/" + copies.findByApplicationIdOrderById(id).getFirst().getId());
            actor = other;
            save(post(path + "/withdraw"));
            assertThat(applications.findById(id).orElseThrow().getStatus()).isEqualTo(ApplicationStatus.WITHDRAWN);
        }
        var original = actor;
        actor = account("lina");
        long shared = submit(ApplicationType.EXPENSE);
        save(post("/applications/" + shared + "/copies").param("ccIds", "" + original.getId()));
        save(post("/applications/" + shared + "/withdraw"));
        actor = original;
        getPage("/copies/" + copies.findByApplicationIdOrderById(shared).getFirst().getId());

        // 非本人任务、已失效的办理对象，均不得产生任何变更。
        expect(get("/applications/" + OUTSIDE + "/revise"), 302, "UNAVAILABLE");
        expect(post("/applications/" + OUTSIDE + "/record").param("line", "0").param("quantity", "1")
                .param("reference", "QA001"), 302, "UNAVAILABLE");
        String task = "/approvals/tasks/" + OUTSIDE;
        expect(post(task + "/decide").param("decision", "approve"), 302, "UNAVAILABLE");
        expect(post(task + "/decide?inline=true").param("decision", "approve")
                .param("applicationId", OUTSIDE), 409, "CONFLICT");
        expect(post(task + "/signers").param("employeeId", "10").param("position", "BEFORE")
                .param("reason", "验证无效任务"), 302, "UNAVAILABLE");
        if (actor.getRole() == Role.FINANCE) {
            getPage("/payments");
            expect(post("/payments/" + OUTSIDE).param("receipt", "QA001"), 302, "UNAVAILABLE");
        } else {
            denied(get("/payments"));
            denied(post("/payments/" + OUTSIDE).param("receipt", "QA001"));
        }
    }

    private void organization() throws Exception {
        var org = actor.getRole().isOrganizationManager();
        for (String path : List.of("/manage", "/roles", "/employees", "/employees/new", "/employees/11/edit",
                "/employees/11/edit?section=assignment", "/employees/11/toggle", "/departments", "/departments/new",
                "/departments/1/edit", "/departments/1/impact", "/delegations", "/delegations?partial=history")) {
            if (org) getPage(path);
            else denied(get(path));
        }
        for (String path : List.of("/employees/new", "/employees/11", "/employees/11/assignment",
                "/departments/new", "/departments/1")) {
            if (org) expect(post(path), 200, "VALIDATION");
            else denied(post(path));
        }
        // 过期表单不能停用或重置测试中的其他在职员工。
        var old = employees.findById(11L).orElseThrow();
        var toggle = post("/employees/11/toggle").param("expectedEnabled", "true").param("revision", "987654");
        var reset = post("/employees/11/reset-password").param("revision", "987654");
        var remove = post("/departments/1/delete").param("revision", "987654");
        if (org) {
            expect(toggle, 200, "CONFLICT");
            expect(reset, 302, "CONFLICT");
            expect(remove, 302, "CONFLICT");
            var after = employees.findById(11L).orElseThrow();
            assertThat(after.isEnabled()).isTrue();
            assertThat(after.getRevision()).isEqualTo(old.getRevision());
            var pair = delegations.desk(actor.getId(), 0).choices().getFirst().key();
            save(post("/delegations").param("pair", pair).param("reason", "组织例会")
                    .param("startDate", LocalDate.now().plusDays(1).toString()).param("startTime", "13:00")
                    .param("endDate", LocalDate.now().plusDays(1).toString()).param("endTime", "14:00"));
            long rule = delegations.history(actor.getId(), 0).items().getContent().getFirst().getId();
            save(post("/delegations/" + rule + "/revoke"));
        } else {
            denied(toggle);
            denied(reset);
            denied(remove);
            denied(post("/delegations"));
            denied(post("/delegations/1/revoke"));
        }
        var admin = actor.getRole().isAdmin();
        for (String path : List.of("/workflow", "/workflow/LEAVE/edit", "/audit", "/admin/cache", "/admin/mail/status",
                "/admin/security", "/calendar/rooms", "/calendar/rooms?edit=1")) {
            if (admin) getPage(path);
            else denied(get(path));
        }
        for (String enabled : List.of("false", "true")) {
            var update = post("/admin/security/chat-watermark").param("enabled", enabled);
            if (admin) assertThat(save(update)).isEqualTo("/admin/security");
            else denied(update);
            var inline = post("/admin/security/chat-watermark?inline=true").param("enabled", enabled);
            if (admin) expect(inline, 200, "SAVED");
            else denied(inline);
        }
        var add = post("/calendar/rooms").param("name", "北区会议室").param("capacity", "8");
        var rename = post("/calendar/rooms/1").param("revision", "0").param("name", "东区会议室").param("capacity", "20");
        if (admin) {
            save(add);
            save(rename);
            assertThat(rooms.findById(1L).orElseThrow().getName()).isEqualTo("东区会议室");
            expect(post("/workflow/LEAVE"), 200, "VALIDATION");
            expect(post("/workflow/LEAVE/trial"), 400, "VALIDATION");
            save(post("/admin/cache/unreadCounts/clear"));
            save(post("/admin/cache/clear-all"));
        } else {
            denied(add);
            denied(rename);
            denied(post("/workflow/LEAVE"));
            denied(post("/workflow/LEAVE/trial"));
            denied(post("/admin/cache/unreadCounts/clear"));
            denied(post("/admin/cache/clear-all"));
        }
    }

    private void publications() throws Exception {
        boolean canPublish = actor.getRole().isBulletinPublisher();
        var sender = actor;
        if (!canPublish) {
            denied(get("/bulletins/new"));
            denied(post("/bulletins"));
            denied(get("/notifications?scope=sent"));
            actor = account("admin");
        }
        getPage("/bulletins/new");
        var title = "测试公告" + uuid();
        save(post("/bulletins").param("kind", "NOTICE").param("title", title).param("content", "请核对日程")
                .param("submissionId", uuid()).param("scope", "all").param("signatureRequired", "true"));
        var owner = actor;
        actor = sender;
        var notice = bulletins.findAll().stream().filter(b -> title.equals(b.getTitle())).findFirst().orElseThrow();
        var path = "/bulletins/" + notice.getId();
        var messages = notifications.findAll().stream().filter(n -> n.getRecipient().getId().equals(actor.getId())
                && path.equals(n.getLink())).findFirst().orElseThrow();
        var id = messages.getId().toString();
        save(post("/notifications/read").param("ids", id));
        expect(get("/notifications/" + id + "/open"), 302, "REDIRECT");
        getPage(path);
        save(post(path + "/sign").param("revision", "0"));
        if (!canPublish) denied(post(path + "/withdraw").param("revision", "0").param("reason", "禁止越权撤回"));
        actor = owner;
        save(post(path + "/withdraw").param("revision", "0").param("reason", "演示结束"));
        actor = sender;
        save(post("/notifications/read-all"));
        save(post("/notifications/clear-read"));
        assertThat(notifications.countByRecipientIdAndReadFalse(actor.getId())).isZero();
    }

    private void mailOffline() throws Exception {
        for (String path : List.of("session", "contacts/10", "messages", "messages/example", "messages/example/attachments/0")) {
            expect(get("/api/mail/" + path), 503, "OFFLINE");
        }
        for (String path : List.of("drafts", "send", "contacts/search", "contacts/resolve")) {
            expect(post("/api/mail/" + path).contentType(MediaType.APPLICATION_JSON)
                    .content(path.endsWith("resolve") ? "[]" : "{}"), 503, "OFFLINE");
        }
        expect(post("/api/mail/messages/example/seen").param("seen", "true"), 503, "OFFLINE");
        expect(post("/api/mail/messages/example/forward-attachments"), 503, "OFFLINE");
        expect(multipart("/api/mail/attachments").file("file", "demo".getBytes()), 503, "OFFLINE");
        expect(delete("/api/mail/drafts/example"), 503, "OFFLINE");
    }

    private void approvalChain() throws Exception {
        actor = account("zhangwei");
        long correction = submit(ApplicationType.LEAVE);
        long task = pending(correction);
        actor = account("manager");
        save(post("/approvals/tasks/" + task + "/decide").param("decision", "return").param("comment", "请补正证明"));
        actor = account("zhangwei");
        getPage("/applications/" + correction + "/revise");
        for (var type : ApplicationType.values()) {
            actor = account("zhangwei");
            long id = submit(type);
            String path = "/applications/" + id;
            for (int step = 0; step < 8; step++) {
                var app = applications.findById(id).orElseThrow();
                if (app.getStatus() != ApplicationStatus.PENDING) break;
                var vote = votes.findById(pending(id)).orElseThrow();
                actor = account(switch (vote.getApproverRole()) {
                    case FINANCE -> "finance";
                    case HR -> "hr";
                    case MANAGER -> "manager";
                    case ADMIN -> type == ApplicationType.SEAL ? "admin2" : "admin";
                    default -> throw new IllegalStateException();
                });
                getPage(path + "/preview?taskId=" + vote.getId());
                expect(post("/approvals/tasks/" + vote.getId() + "/decide?inline=true").param("decision", "approve")
                        .param("applicationId", "" + id), 200, "APPROVED");
            }
            assertThat(applications.findById(id).orElseThrow().getStatus()).isEqualTo(ApplicationStatus.APPROVED);
            if (type == ApplicationType.EXPENSE) {
                actor = account("finance");
                save(post("/payments/" + id).param("receipt", "MATRIX" + id));
                assertThat(applications.findById(id).orElseThrow().getPaidAt()).isNotNull();
            }
            if (type == ApplicationType.SEAL || type == ApplicationType.PROCUREMENT) {
                actor = account(type == ApplicationType.SEAL ? "admin" : "zhangwei");
                save(post(path + "/record").param("line", "0").param("quantity", "1")
                        .param("version", "V1").param("reference", "MATRIX" + id));
            }
        }
    }
}
