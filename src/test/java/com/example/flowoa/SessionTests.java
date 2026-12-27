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

    private String loginPage(String url) throws Exception {
        return mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void testProfileNeverBootsAnIdentityProvider() throws Exception {
        assertThat(loginPage("/login/sso-status")).contains("\"state\":\"off\"");
        assertThat(loginPage("/login")).doesNotContain("统一身份认证", "/js/login.js");
    }

    @Test
    void logoutShowsOnlyTheTemporaryStatus() throws Exception {
        var session = login("123456");
        mvc.perform(post("/logout").session(session).with(csrf())).andExpect(redirectedUrl("/login?logout"));
        assertThat(session.isInvalid()).isTrue();

        assertThat(loginPage("/login?logout")).contains("已安全退出登录", "role=\"status\"", "logout-toast")
                .doesNotContain("使用员工账号和密码进入工作台");
        assertThat(loginPage("/login")).contains("登录 FlowOA", "登录账号", "登录密码")
                .doesNotContain("已安全退出登录", "使用员工账号和密码进入工作台", "sso-login", "/oauth2/authorization");
    }

    @Test
    void passwordChangeShowsOnlyTheConfirmation() throws Exception {
        assertThat(loginPage("/login?changed")).contains("密码已更新，请使用新密码登录。", "role=\"status\"")
                .doesNotContain("已安全退出登录", "使用员工账号和密码进入工作台");
    }

    @Test
    void loginAlertsTakePrecedenceOverSuccessMessages() throws Exception {
        assertThat(loginPage("/login?error&logout")).contains("账号或密码不正确", "role=\"alert\"")
                .doesNotContain("已安全退出登录");
        assertThat(loginPage("/login?expired&logout&changed")).contains("登录已失效", "role=\"alert\"")
                .doesNotContain("已安全退出登录", "密码已更新");
    }

    @Test
    void profileShowsPasswordFeedbackOnlyWhenNeeded() throws Exception {
        var session = login("123456");
        var profile = mvc.perform(get("/profile").session(session)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(profile).contains("placeholder=\"请输入原密码\"")
                .doesNotContain("演示账号", "本地密码", "所有设备需重新登录", "临时密码", "新密码不能与原密码相同");
        for (String original : new String[]{"", "wrong-password"}) {
            var result = mvc.perform(post("/profile/password").session(session).with(csrf())
                            .param("currentPassword", original).param("newPassword", "changedInTest42")
                            .param("confirmPassword", "changedInTest42"))
                    .andExpect(status().isOk()).andReturn().getResponse();
            assertThat(result.getContentAsString()).contains(original.isEmpty() ? "请输入原密码</p>" : "原密码不正确");
        }
        assertThat(session.isInvalid()).isFalse();
    }

    @Test
    void passwordReuseIsRejectedEvenWithoutBrowserValidation() throws Exception {
        var session = login("123456");
        var result = mvc.perform(post("/profile/password").session(session).with(csrf())
                        .param("currentPassword", "123456").param("newPassword", "123456").param("confirmPassword", "123456"))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(result.getContentAsString()).contains("新密码不能与原密码相同").doesNotContain("BCrypt");
        assertThat(session.isInvalid()).isFalse();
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
        var profile = mvc.perform(get("/profile").session(restricted)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(profile).contains("在「原密码」中输入临时密码");
        change(restricted, temporary);
    }
}
