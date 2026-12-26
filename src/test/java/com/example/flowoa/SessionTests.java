package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.service.EmployeeService;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SessionTests {
    private MockMvc mvc;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockHttpSession login(String password) throws Exception {
        return (MockHttpSession) mvc.perform(post("/login").with(csrf())
                        .param("username", "zhangwei").param("password", password))
                .andExpect(redirectedUrl("/dashboard")).andReturn().getRequest().getSession(false);
    }

    private void change(MockHttpSession session, String current) throws Exception {
        mvc.perform(post("/profile/password").session(session).with(csrf())
                .param("currentPassword", current).param("newPassword", "changedInTest42")
                .param("confirmPassword", "changedInTest42")).andExpect(redirectedUrl("/login?changed"));
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/dashboard").session(login("changedInTest42"))).andExpect(status().isOk());
    }

    @Test
    void logoutShowsStatusInPlaceOfTheLoginHint() throws Exception {
        var session = login("123456");
        mvc.perform(post("/logout").session(session).with(csrf())).andExpect(redirectedUrl("/login?logout"));
        assertThat(session.isInvalid()).isTrue();

        var loggedOut = mvc.perform(get("/login?logout")).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(loggedOut.getContentAsString()).contains("已安全退出登录", "role=\"status\"")
                .doesNotContain("使用员工账号和密码进入工作台");
        var loginPage = mvc.perform(get("/login")).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(loginPage.getContentAsString()).contains("使用员工账号和密码进入工作台").doesNotContain("已安全退出登录");
    }

    @Test
    void passwordChangeExpiresOtherSessions() throws Exception {
        var other = login("123456");
        change(login("123456"), "123456");
        mvc.perform(get("/profile").session(other)).andExpect(redirectedUrl("/login?expired"));
    }

    @Test
    void resetExpiresAllSessionsAndRequiresChange(@Autowired EmployeeService service,
                                                  @Autowired EmployeeRepository employees) throws Exception {
        var a = login("123456");
        var b = login("123456");
        Long target = employees.findByUsername("zhangwei").orElseThrow().getId();
        Long admin = employees.findByUsername("admin").orElseThrow().getId();
        String temporary = service.resetPassword(target, admin);
        assertThat(temporary).isNotEqualTo("123456");
        mvc.perform(get("/dashboard").session(a)).andExpect(redirectedUrl("/login?expired"));
        mvc.perform(get("/profile").session(b)).andExpect(redirectedUrl("/login?expired"));
        var restricted = login(temporary);
        mvc.perform(get("/applications").session(restricted)).andExpect(redirectedUrl("/profile"));
        mvc.perform(get("/profile").session(restricted)).andExpect(status().isOk());
        change(restricted, temporary);
    }
}
