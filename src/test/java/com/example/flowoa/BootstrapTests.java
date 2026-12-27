package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.config.DataInitializer;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.Role;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalFlowRepository;
import com.example.flowoa.repository.ApprovalFlowStepRepository;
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
        assertThat(flows.count()).isEqualTo(ApplicationType.values().length);
        assertThat(applications.count()).isZero();
    }

    @Test
    @Transactional
    void upgradeAddsOnlyTheMissingRoomFlowAndPreservesAdministratorChanges(
            @Autowired DataInitializer initializer, @Autowired ApprovalFlowRepository flows,
            @Autowired ApprovalFlowStepRepository steps) {
        var room = flows.findByType(ApplicationType.ROOM).orElseThrow();
        steps.deleteByFlowId(room.getId());
        flows.deleteById(room.getId());
        var leave = flows.findByType(ApplicationType.LEAVE).orElseThrow();
        leave.setName("自定义休假流程");
        flows.flush();
        initializer.run();
        var added = flows.findByType(ApplicationType.ROOM).orElseThrow();
        assertThat(steps.findByFlowIdOrderByStepOrderAsc(added.getId())).singleElement()
                .satisfies(step -> assertThat(step.getApproverRole()).isEqualTo(Role.HR));
        added.setEnabled(false);
        added.setName("会议场地申请");
        flows.flush();
        initializer.run();
        assertThat(flows.count()).isEqualTo(ApplicationType.values().length);
        assertThat(flows.findByType(ApplicationType.LEAVE).orElseThrow().getName()).isEqualTo("自定义休假流程");
        var saved = flows.findByType(ApplicationType.ROOM).orElseThrow();
        assertThat(saved.isEnabled()).isFalse();
        assertThat(saved.getName()).isEqualTo("会议场地申请");
    }
}
