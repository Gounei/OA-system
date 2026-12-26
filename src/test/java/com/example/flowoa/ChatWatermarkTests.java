package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.AuditLog;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.SecuritySettings;
import com.example.flowoa.repository.AuditLogRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.SecuritySettingsRepository;
import com.example.flowoa.security.OaUserDetails;

import jakarta.persistence.EntityManager;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:chat_watermark;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@Transactional
class ChatWatermarkTests {
    private static final String PAGE = "/admin/security";
    private static final String UPDATE = PAGE + "/chat-watermark";
    @Autowired private EmployeeRepository employees;
    @Autowired private AuditLogRepository audit;
    @Autowired private SecuritySettingsRepository settings;
    @Autowired private EntityManager persistence;
    private MockMvc mvc;

    @BeforeEach
    void setup(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private Employee employee(String username) {
        return employees.findByUsername(username).orElseThrow();
    }

    private RequestPostProcessor as(String username) {
        return user(new OaUserDetails(employee(username)));
    }

    private List<AuditLog> changes() {
        return audit.search(null, "聊天水印设置", Pageable.unpaged()).getContent();
    }

    private void setEnabled(boolean enabled) throws Exception {
        mvc.perform(post(UPDATE).with(as("admin")).with(csrf()).param("enabled", Boolean.toString(enabled)))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(PAGE));
        persistence.flush();
        persistence.clear();
        mvc.perform(get(PAGE).with(as("admin"))).andExpect(status().isOk())
                .andExpect(model().attribute("chatWatermarkEnabled", enabled));
    }

    private void checkSync(String username, boolean enabled) throws Exception {
        var viewer = employee(username);
        var peer = employee("zhangwei".equals(username) ? "manager" : "zhangwei");
        String label = viewer.getFullName() + " · " + viewer.getEmployeeNo();
        var watermark = enabled ? jsonPath("$.watermark").value(label) : jsonPath("$.watermark").doesNotExist();
        mvc.perform(get("/api/chat").with(as(username))).andExpect(status().isOk()).andExpect(watermark);
        for (String id : List.of("0", peer.getId().toString())) {
            mvc.perform(get("/api/chat").with(as(username)).param("peer", id))
                    .andExpect(status().isOk()).andExpect(watermark);
            mvc.perform(get("/api/chat").with(as(username)).param("peer", id)
                            .param("resume", "true").param("after", "0"))
                    .andExpect(status().isOk()).andExpect(watermark);
        }
    }

    @Test
    void inlineUpdateRetainsAuthorizationValidationAndAuditWithoutRedirect() throws Exception {
        String url = UPDATE + "?inline=true";
        mvc.perform(post(url).with(as("admin")).param("enabled", "false")).andExpect(status().isForbidden());
        mvc.perform(post(url).with(as("hr")).with(csrf()).param("enabled", "false")).andExpect(status().isForbidden());
        mvc.perform(post(url).with(as("admin")).with(csrf()).param("enabled", "true", "false"))
                .andExpect(status().isBadRequest());
        assertThat(changes()).isEmpty();
        mvc.perform(post(url).with(as("admin")).with(csrf()).param("enabled", "false"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.actor").value(employee("admin").getId()))
                .andExpect(jsonPath("$.enabled").value(false));
        assertThat(changes()).hasSize(1);
        checkSync("zhangwei", false);
    }

    @Test
    void unconfiguredPolicyShowsEachViewersIdentityInCompanyAndDirectChatsWithoutWritingSettings() throws Exception {
        assertThat(settings.count()).isZero();
        mvc.perform(get(PAGE).with(as("admin"))).andExpect(status().isOk())
                .andExpect(model().attribute("chatWatermarkEnabled", true));
        for (String username : List.of("zhangwei", "manager", "hr", "finance", "admin")) checkSync(username, true);
        assertThat(settings.count()).isZero();
        assertThat(changes()).isEmpty();
    }

    @Test
    void anExistingSessionUsesTheViewersCurrentProfileOnTheNextSync() throws Exception {
        var viewer = employee("zhangwei");
        var signedIn = user(new OaUserDetails(viewer));
        viewer.setFullName("张晨");
        viewer.setEmployeeNo("WM0007");
        employees.saveAndFlush(viewer);
        persistence.clear();
        for (String id : List.of("0", employee("manager").getId().toString())) {
            mvc.perform(get("/api/chat").with(signedIn).param("peer", id).param("resume", "true").param("after", "0"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.watermark").value("张晨 · WM0007"));
        }
    }

    @Test
    void anExistingExplicitlyDisabledPolicySurvivesTheNewDefault() throws Exception {
        var policy = new SecuritySettings();
        policy.setChatWatermarkEnabled(false);
        settings.saveAndFlush(policy);
        persistence.clear();
        mvc.perform(get(PAGE).with(as("admin"))).andExpect(status().isOk())
                .andExpect(model().attribute("chatWatermarkEnabled", false));
        checkSync("zhangwei", false);
        checkSync("admin", false);
        assertThat(changes()).isEmpty();
    }

    @Test
    void onlyAdministratorsCanSeeAndChangeTheSetting() throws Exception {
        var admin = mvc.perform(get("/manage").with(as("admin"))).andExpect(status().isOk());
        var hr = mvc.perform(get("/manage").with(as("hr"))).andExpect(status().isOk());
        assertThat(admin.andReturn().getResponse().getContentAsString()).contains(PAGE);
        assertThat(hr.andReturn().getResponse().getContentAsString()).doesNotContain(PAGE);
        for (String username : List.of("zhangwei", "manager", "hr", "finance")) {
            mvc.perform(get(PAGE).with(as(username))).andExpect(status().isForbidden());
            mvc.perform(post(UPDATE).with(as(username)).with(csrf()).param("enabled", "false"))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post(UPDATE).with(as("admin")).param("enabled", "false")).andExpect(status().isForbidden());
        mvc.perform(get(PAGE).with(as("admin"))).andExpect(model().attribute("chatWatermarkEnabled", true));
        assertThat(changes()).isEmpty();
    }

    @Test
    void invalidOrRepeatedRequestsCannotSilentlyDisableThePolicyOrDuplicateItsAudit() throws Exception {
        setEnabled(true);
        mvc.perform(post(UPDATE).with(as("admin")).with(csrf())).andExpect(status().isBadRequest());
        mvc.perform(post(UPDATE).with(as("admin")).with(csrf()).param("enabled", "invalid"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(UPDATE).with(as("admin")).with(csrf()).param("enabled", "false", "true"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(PAGE).with(as("admin"))).andExpect(model().attribute("chatWatermarkEnabled", true));
        assertThat(changes()).isEmpty();
        setEnabled(false);
        setEnabled(false);
        assertThat(changes()).singleElement().satisfies(log -> assertThat(log.getDetail()).contains("关闭"));
    }

    @Test
    void disablingAndReEnablingAffectsBothChatTypesAndAuditsEachChangeOnce() throws Exception {
        setEnabled(false);
        checkSync("zhangwei", false);
        setEnabled(true);
        checkSync("zhangwei", true);
        checkSync("manager", true);
        var logs = changes();
        assertThat(logs).hasSize(2)
                .allSatisfy(log -> assertThat(log.getActor().getUsername()).isEqualTo("admin"));
        assertThat(logs).extracting(AuditLog::getDetail).anyMatch(detail -> detail.contains("关闭"));
        assertThat(logs).extracting(AuditLog::getDetail).anyMatch(detail -> detail.contains("开启"));
    }
}
