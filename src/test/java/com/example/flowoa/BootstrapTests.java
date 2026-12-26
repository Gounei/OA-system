package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import com.example.flowoa.config.DataInitializer;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalFlowRepository;
import com.example.flowoa.repository.EmployeeRepository;

@SpringBootTest(properties = {
        "spring.cache.type=none", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.datasource.url=jdbc:h2:mem:bootstrap_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "OA_BOOTSTRAP_PASSWORD=isolated-test-only"
})
@ActiveProfiles("prod")
class BootstrapTests {
    @Test
    void emptyDeploymentHasOnlyBootstrapAdminAndNoDemoApplications(
            @Autowired DataInitializer initializer, @Autowired EmployeeRepository users,
            @Autowired ApprovalFlowRepository flows, @Autowired ApprovalApplicationRepository applications) {
        initializer.run();
        assertThat(users.count()).isOne();
        assertThat(users.findByUsername("admin").orElseThrow().isPasswordChangeRequired()).isTrue();
        assertThat(flows.count()).isEqualTo(5);
        assertThat(applications.count()).isZero();
    }
}
