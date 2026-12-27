package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("test")
@WithUserDetails("zhangwei")
@Transactional
class ApplicationAmountTests {
    private MockMvc mvc;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1 2", "1e3", "12.345", "10000000000", "0", "-1"})
    void invalidAmountIsNotSilentlyConverted(String amount) throws Exception {
        for (String url : new String[]{"/applications/drafts", "/applications/new/expense"}) {
            var html = mvc.perform(post(url).with(csrf()).param("type", "EXPENSE")
                            .param("submissionId", UUID.randomUUID().toString()).param("amount", amount)
                            .param("title", "项目差旅报销").param("reason", "出差期间交通费"))
                    .andExpect(model().attributeHasFieldErrors("form", "amount"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(html).contains("value=\"" + amount + "\"").doesNotContain("Failed to convert");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0.01", "9999999999.99"})
    void draftSupportsMissingAmountAndValidBoundaries(String amount) throws Exception {
        mvc.perform(post("/applications/drafts").with(csrf()).param("type", "EXPENSE")
                        .param("submissionId", UUID.randomUUID().toString()).param("amount", amount))
                .andExpect(redirectedUrl("/applications/drafts"));
    }
}
