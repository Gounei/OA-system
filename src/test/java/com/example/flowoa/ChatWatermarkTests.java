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
import com.example.flowoa.repository.AuditLogRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:chat_watermark;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@Transactional
class ChatWatermarkTests {
    private static final String PAGE = "/admin/security";
    private static final String UPDATE = PAGE + "/chat-watermark";
    @Autowired private EmployeeRepository employees;
    @Autowired private AuditLogRepository audit;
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
        return audit.search(null, "私聊水印设置", Pageable.unpaged()).getContent();
    }

    private void setEnabled(boolean enabled) throws Exception {
        mvc.perform(post(UPDATE).with(as("admin")).with(csrf()).param("enabled", Boolean.toString(enabled)))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(PAGE));
        mvc.perform(get(PAGE).with(as("admin"))).andExpect(status().isOk())
                .andExpect(model().attribute("chatWatermarkEnabled", enabled));
    }

    @Test
    void onlyAdministratorsCanSeeAndChangeTheSetting() throws Exception {
        var admin = mvc.perform(get("/manage").with(as("admin"))).andExpect(status().isOk());
        var hr = mvc.perform(get("/manage").with(as("hr"))).andExpect(status().isOk());
        assertThat(admin.andReturn().getResponse().getContentAsString()).contains(PAGE);
        assertThat(hr.andReturn().getResponse().getContentAsString()).doesNotContain(PAGE);
        for (String username : List.of("zhangwei", "manager", "hr", "finance")) {
            mvc.perform(get(PAGE).with(as(username))).andExpect(status().isForbidden());
            mvc.perform(post(UPDATE).with(as(username)).with(csrf()).param("enabled", "true"))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post(UPDATE).with(as("admin")).param("enabled", "true")).andExpect(status().isForbidden());
        mvc.perform(get(PAGE).with(as("admin"))).andExpect(model().attribute("chatWatermarkEnabled", false));
        assertThat(changes()).isEmpty();
    }

    @Test
    void invalidOrRepeatedRequestsCannotSilentlyDisableThePolicyOrDuplicateItsAudit() throws Exception {
        setEnabled(true);
        setEnabled(true);
        mvc.perform(post(UPDATE).with(as("admin")).with(csrf())).andExpect(status().isBadRequest());
        mvc.perform(post(UPDATE).with(as("admin")).with(csrf()).param("enabled", "invalid"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(UPDATE).with(as("admin")).with(csrf()).param("enabled", "false", "true"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(PAGE).with(as("admin"))).andExpect(model().attribute("chatWatermarkEnabled", true));
        assertThat(changes()).singleElement().satisfies(log -> assertThat(log.getDetail()).contains("开启"));
    }

    @Test
    void eachViewerGetsTheirOwnIdentityOnEverySyncUntilDisabled() throws Exception {
        var staff = employee("zhangwei");
        var manager = employee("manager");
        var viewer = as("zhangwei");
        mvc.perform(get("/api/chat").with(viewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.watermark").doesNotExist());

        setEnabled(true);
        for (Employee actor : List.of(staff, manager, employee("admin"))) {
            String label = actor.getFullName() + " · " + actor.getEmployeeNo();
            Long peer = actor.getId().equals(staff.getId()) ? manager.getId() : staff.getId();
            mvc.perform(get("/api/chat").with(as(actor.getUsername())))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.watermark").value(label));
            mvc.perform(get("/api/chat").with(as(actor.getUsername())).param("peer", peer.toString())
                            .param("resume", "true").param("after", "0"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.watermark").value(label));
        }
        setEnabled(false);
        mvc.perform(get("/api/chat").with(viewer).param("peer", manager.getId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.watermark").doesNotExist());
        var logs = changes();
        assertThat(logs).hasSize(2)
                .allSatisfy(log -> assertThat(log.getActor().getUsername()).isEqualTo("admin"));
        assertThat(logs).extracting(AuditLog::getDetail).anyMatch(detail -> detail.contains("关闭"));
    }
}
