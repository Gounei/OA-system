package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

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

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.WorkspaceFavorite;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalFlowRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.WorkspaceFavoriteRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.WorkspaceService;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@WithUserDetails("zhangwei")
class WorkspaceHomeTests {
    @Autowired private WorkspaceService service;
    @Autowired private WorkspaceFavoriteRepository favorites;
    @Autowired private EmployeeRepository employees;
    @Autowired private ApprovalFlowRepository flows;
    private MockMvc mvc;

    @BeforeEach
    void setup(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private String html(String url) throws Exception {
        return mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private OaUserDetails actor(String name) {
        return new OaUserDetails(employees.findByUsername(name).orElseThrow());
    }

    @Test
    void dashboardPollReturnsOnlyCountersUntilTheQueueChanges() throws Exception {
        var version = java.util.regex.Pattern.compile("data-version=\"(-?[0-9]+)\"")
                .matcher(html("/dashboard/queue"));
        assertThat(version.find()).isTrue();
        var same = mvc.perform(get("/dashboard/queue").param("version", version.group(1)))
                .andExpect(status().isNoContent()).andReturn().getResponse();
        assertThat(same.getContentAsByteArray()).isEmpty();
        assertThat(same.getHeader("X-Flow-Actor")).isEqualTo(actor("zhangwei").getId().toString());
        assertThat(same.getHeader("X-Flow-Unread")).isNotNull();
        var changed = html("/dashboard/queue?version=" + (Integer.parseInt(version.group(1)) ^ 1));
        assertThat(changed).contains("class=\"awaiting panel\"").doesNotContain("id=\"sidebar\"");
        assertThat(html("/api/notifications/unread-count?includeChat=false"))
                .contains("\"unread\"", "\"pending\"").doesNotContain("\"chat\"");
    }

    @Test
    void shortcutsAreBoundToOwnerAndAvailableCatalog() throws Exception {
        assertThat(html("/apps")).contains("预订会议", "草稿箱").doesNotContain("员工管理", "付款台账");
        mvc.perform(get("/manage")).andExpect(status().isForbidden());
        mvc.perform(get("/roles")).andExpect(status().isForbidden());
        mvc.perform(post("/apps/favorites").param("path", "/chat").param("pinned", "true"))
                .andExpect(status().isForbidden());
        for (String path : new String[]{"/employees", "/payments", "https://example.org", "/logout"}) {
            mvc.perform(post("/apps/favorites").with(csrf()).param("path", path).param("pinned", "true"))
                    .andExpect(status().isForbidden());
        }
        for (boolean add : new boolean[]{true, true, false}) {
            mvc.perform(post("/apps/favorites").with(csrf()).param("path", "/calendar/new?meeting=true")
                    .param("pinned", Boolean.toString(add))).andExpect(status().is3xxRedirection());
            assertThat(service.desktop(actor("zhangwei")).paths()).hasSize(add ? 1 : 0);
            assertThat(service.desktop(actor("manager")).paths()).isEmpty();
        }
    }

    private void legacyFavorites(OaUserDetails actor, String... paths) {
        var owner = employees.getReferenceById(actor.getId());
        for (String path : paths) favorites.save(new WorkspaceFavorite(owner, path));
        favorites.flush();
    }

    @Test
    void olderBulletinFavoriteRetainsPositionAndDuplicatesDoNotConsumeCapacity() {
        var user = actor("zhangwei");
        legacyFavorites(user, "/tasks", "/bulletins", "/chat", "/notifications", "/contacts",
                "/calendar", "/todos", "/profile");
        var seven = List.of("/tasks", "/notifications", "/chat", "/contacts", "/calendar", "/todos", "/profile");
        var desktop = service.desktop(user);
        assertThat(desktop.paths()).containsExactlyElementsOf(seven);
        assertThat(desktop.shortcuts(user.getRole())).extracting(e -> e.title())
                .containsOnlyOnce("通知中心").doesNotContain("公告与制度");
        assertThat(desktop.entries()).extracting(e -> e.url()).containsOnlyOnce("/notifications")
                .doesNotContain("/bulletins");

        service.pin(user, "/copies", true);
        service.pin(user, "/notifications", true);
        service.pin(user, "/bulletins", true);
        assertThat(favorites.findByOwnerIdOrderById(user.getId())).extracting(WorkspaceFavorite::getPath)
                .containsExactly("/tasks", "/notifications", "/chat", "/contacts",
                        "/calendar", "/todos", "/profile", "/copies");
        assertThatThrownBy(() -> service.pin(user, "/approvals", true)).isInstanceOf(BusinessException.class);
    }

    @Test
    void bothOldAndNewButtonsUnpinAllAliasesForOnlyTheirOwner() {
        var user = actor("zhangwei");
        var other = actor("manager");
        legacyFavorites(user, "/notifications", "/chat", "/bulletins", "/tasks");
        legacyFavorites(other, "/bulletins", "/calendar");
        assertThat(service.desktop(user).paths()).containsExactly("/notifications", "/chat", "/tasks");
        service.pin(user, "/notifications", false);
        assertThat(service.desktop(user).paths()).containsExactly("/chat", "/tasks");
        service.pin(user, "/bulletins", true);
        assertThat(service.desktop(user).paths()).containsExactly("/chat", "/tasks", "/notifications");
        service.pin(user, "/bulletins", false);
        assertThat(favorites.findByOwnerIdOrderById(user.getId())).extracting(WorkspaceFavorite::getPath)
                .containsExactly("/chat", "/tasks");
        assertThat(service.desktop(other).paths()).containsExactly("/notifications", "/calendar");
        service.pin(other, "/tasks", true);
        assertThat(favorites.findByOwnerIdOrderById(other.getId())).extracting(WorkspaceFavorite::getPath)
                .containsExactly("/notifications", "/calendar", "/tasks");
    }

    @Test
    void roomApplicationAndCalendarMeetingAreDistinctLaunchers() throws Exception {
        for (var path : List.of("/apps", "/applications/new")) {
            assertThat(html(path)).contains("href=\"/applications/new/room\"", "会议室预约", "#quick-room");
        }
        flows.findByType(ApplicationType.ROOM).orElseThrow().setEnabled(false);
        assertThat(html("/dashboard")).doesNotContain("href=\"/applications/new/room\"");
        assertThat(html("/apps")).contains("href=\"/calendar/new?meeting=true\"")
                .doesNotContain("href=\"/applications/new/room\"");
        assertThat(html("/applications/new")).contains("暂不可用").doesNotContain("href=\"/applications/new/room\"");
    }

    @Test
    @WithUserDetails("admin")
    void roomWorkflowCanBeConfiguredByAttendeeCount() throws Exception {
        assertThat(html("/workflow/ROOM/edit")).contains("参会人数（含组织者）", "人事行政复核",
                "data-condition-limit=\"51\"", "data-condition-unit=\"人\"");
    }

    @Test
    void hiddenWorkflowDisappearsFromAllLaunchers() throws Exception {
        var actor = actor("zhangwei");
        service.pin(actor, "/applications/new/trip", true);
        flows.findByType(ApplicationType.TRIP).orElseThrow().setEnabled(false);
        assertThat(service.desktop(actor).paths()).isEmpty();
        assertThat(html("/apps")).doesNotContain("href=\"/applications/new/trip\"");
        assertThat(html("/dashboard")).contains("#quick-dashboard")
                .doesNotContain("href=\"/applications/new/trip\"", "href=\"/applications/new/room\"");
        assertThat(html("/search?q=出差申请&type=apps")).doesNotContain("href=\"/applications/new/trip\"");
    }

    @Test
    void favoritesAreOrderedAndBounded() {
        var user = actor("manager");
        var entries = service.desktop(user).entries();
        for (int i = 0; i < 8; i++) service.pin(user, entries.get(i).url(), true);
        assertThat(service.desktop(user).pinned()).containsExactlyElementsOf(entries.subList(0, 8));
        var path = entries.get(8).url();
        assertThatThrownBy(() -> service.pin(user, path, true)).isInstanceOf(BusinessException.class);
    }

    @Test
    @WithUserDetails("hr")
    void hrCanManageOrganizationOnly() throws Exception {
        assertThat(html("/manage")).contains("管理概览", "返回工作台", "部门管理", "员工管理")
                .doesNotContain("会议室管理", "审批流程", "缓存管理", "审计日志");
        assertThat(html("/employees")).contains("返回工作台");
        assertThat(html("/roles")).contains("财务专员", "本人和经办申请", "全公司", "role=MANAGER", "enabled=true");
        assertThat(html("/delegations")).contains("返回工作台", "审批代理");
        assertThat(html("/dashboard")).contains("管理后台").doesNotContain("返回工作台");
    }

    @Test
    @WithUserDetails("admin")
    void adminCanNavigateBetweenSpaces() throws Exception {
        assertThat(html("/manage")).contains("会议室管理", "审批流程", "审计日志", "缓存管理");
        assertThat(html("/calendar/rooms")).contains("返回工作台", "管理概览");
        assertThat(html("/dashboard")).contains("我的待办", "常用应用", "快速发起");
        assertThat(html("/api/notifications/unread-count?dashboard=true")).contains("queueVersion");
    }
}
