package com.example.flowoa.mail;

import static com.example.flowoa.mail.MailModels.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:mail_directory;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@Transactional
class MailDirectoryTest {
    @Autowired MailDirectory directory;
    @Autowired EmployeeRepository employees;
    @MockBean MailAccounts accounts;
    private final Map<String, MailAccounts.BoundAddress> bindings = new HashMap<>();
    private Employee actor;
    private Employee target;

    @BeforeEach
    void setup() {
        actor = employees.findByUsername("zhangwei").orElseThrow();
        target = employees.findByUsername("wangfang").orElseThrow();
        bind(actor, "sender@flowoa.test");
        bind(target, "wf@flowoa.test");
        when(accounts.current(any())).thenReturn(new MailAccounts.Credentials("sender@flowoa.test", "secret", actor.getFullName()));
        when(accounts.directory()).thenReturn(bindings);
    }

    private void bind(Employee employee, String address) {
        bindings.put(employee.getUsername(), new MailAccounts.BoundAddress(employee.getId(), address));
    }

    @Test
    void pageSearchTypedSelectionAndWriteUseOneDirectory() {
        for (int i = 0; i < 23; i++) {
            var e = new Employee();
            e.setUsername("directory" + i);
            e.setFullName("同事" + (i < 2 ? "重名" : i));
            e.setRole(Role.EMPLOYEE);
            e.setPasswordHash("test");
            e.setDepartment(actor.getDepartment());
            e.setEmail("personal" + i + "@example.org");
            bind(employees.save(e), "colleague" + i + "@flowoa.test");
        }
        var first = directory.search(new DirectoryQuery("", 0));
        var second = directory.search(new DirectoryQuery("", 1));
        assertThat(first.contacts()).hasSize(20);
        assertThat(first.more()).isTrue();
        assertThat(second.contacts()).hasSize(5).doesNotContainAnyElementsOf(first.contacts());
        assertThat(second.more()).isFalse();
        assertThat(directory.search(new DirectoryQuery("%_", 0)).contacts()).isEmpty();
        assertThat(directory.search(new DirectoryQuery("personal", 0)).contacts()).isEmpty();
        assertThat(directory.search(new DirectoryQuery("WF@", 0)).contacts()).containsExactly(directory.recipient(target.getId()));
        assertThat(directory.resolve(List.of("王芳", "SENDER@flowoa.test"))).extracting(Contact::id)
                .containsExactly(target.getId(), actor.getId());
        assertThatThrownBy(() -> directory.resolve(List.of("同事重名"))).isInstanceOf(MailException.class);
        var input = new MailEdits.Input("12345678", null, List.of("wf@flowoa.test"), null, "项目回顾", "", null);
        assertThat(directory.forWrite(input)).containsExactly(directory.recipient(target.getId()));
        target.setEnabled(false);
        assertThat(directory.forWrite(input)).isEmpty();
        assertThatThrownBy(() -> directory.recipient(target.getId())).isInstanceOf(MailException.class);
    }

    @Test
    void linksPassOnlyTheEmployeeIdAndSessionContainsNoDirectory(@Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var staff = new OaUserDetails(actor);
        mvc.perform(get("/contacts").with(user(staff))).andExpect(status().isOk())
                .andExpect(content().string(containsString("/mail?composeTo=" + target.getId())))
                .andExpect(content().string(containsString("mailto:" + target.getEmail())))
                .andExpect(content().string(not(containsString("/mail?composeTo=" + employees.findByUsername("lina").orElseThrow().getId()))));
        mvc.perform(get("/api/mail/session").with(user(staff))).andExpect(status().isOk())
                .andExpect(jsonPath("$.contacts").doesNotExist()).andExpect(content().string(not(containsString("secret"))));
        mvc.perform(get("/api/mail/contacts/" + target.getId()).with(user(staff)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value("wf@flowoa.test"));
        mvc.perform(post("/api/mail/contacts/search").with(user(staff)).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/mail/contacts/search").with(user(staff)).with(csrf())
                        .contentType("application/json").content("{\"q\":\"王芳\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.contacts[0].email").value("wf@flowoa.test"));
        mvc.perform(post("/api/mail/contacts/resolve").with(user(staff)).with(csrf())
                        .contentType("application/json").content("[\"王芳\"]"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].email").value("wf@flowoa.test"));
    }
}
