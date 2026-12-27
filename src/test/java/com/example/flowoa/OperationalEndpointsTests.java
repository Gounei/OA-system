package com.example.flowoa;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:operations;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "OA_METRICS_ENABLED=true", "OA_METRICS_TOKEN=integration-test-only-0123456789012345"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class OperationalEndpointsTests {
    @Autowired MockMvc mvc;

    @Test
    void probeReturnsStatusOnlyAndCollectorUsesSeparateCredentials() throws Exception {
        mvc.perform(get("/healthz")).andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"UP\"}", true));
        mvc.perform(get("/internal/metrics").header("Authorization", "Bearer incorrect"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/internal/metrics").header("Authorization", "Bearer integration-test-only-0123456789012345"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("jvm_memory_used_bytes")));
    }

    @Test
    @WithUserDetails("admin")
    void evenAnAdministratorCannotScrapeOrInspectDisabledEndpoints() throws Exception {
        mvc.perform(get("/internal/metrics")).andExpect(status().isForbidden());
        mvc.perform(get("/healthz/db")).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/env")).andExpect(status().isNotFound());
    }
}
