package com.example.flowoa.mail;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("test")
class MailStatusTest {
    @Test
    void onlyAdministratorsCanReadNonSensitiveStatus(@Autowired WebApplicationContext context,
                                                     @Autowired EmployeeRepository employees) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String url = "/admin/mail/status";
        mvc.perform(get(url)).andExpect(status().is3xxRedirection());
        var staff = new OaUserDetails(employees.findByUsername("zhangwei").orElseThrow());
        mvc.perform(get(url).with(user(staff))).andExpect(status().isForbidden());
        var admin = new OaUserDetails(employees.findByUsername("admin").orElseThrow());
        mvc.perform(get(url).with(user(admin))).andExpect(status().isOk())
                .andExpect(content().json("""
                        {"state":"off","mode":"off","domain":""}
                        """, true));
    }
}
