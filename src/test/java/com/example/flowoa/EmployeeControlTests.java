package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.EmployeeEdit;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.AuditLogRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.service.DepartmentService;
import com.example.flowoa.service.EmployeeService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:employee-control;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@Transactional
@WithUserDetails("admin")
class EmployeeControlTests {
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeService people;
    @Autowired DepartmentService departments;
    @Autowired AuditLogRepository audit;
    private MockMvc mvc;

    @BeforeEach
    void setup(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private Employee person(String username) {
        return employees.findByUsername(username).orElseThrow();
    }

    private String page(String path) throws Exception {
        return mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private EmployeeEdit.Assignment role(Employee e, Role next) {
        return new EmployeeEdit.Assignment(e.getPosition(), e.getDepartment().getId(), next, e.getRevision());
    }

    @Test
    void employeeSearchTreatsWildcardsLiterallyAndBoundsThePage() {
        var target = person("finance2");
        target.setPosition("成本_复核!50%");
        employees.flush();
        for (String keyword : List.of("_", "%", "复核!50%")) {
            var found = people.search(keyword, null, null, null, Integer.MAX_VALUE);
            assertThat(found.getNumber()).isZero();
            assertThat(found.getContent()).containsExactly(target);
        }
        var last = people.search("", null, null, null, 999);
        assertThat(last.getNumber()).isEqualTo(last.getTotalPages() - 1);
        assertThat(last.getContent()).isNotEmpty();
        assertThat(people.search("没有此员工", null, null, null, 42).getNumber()).isZero();
    }

    @Test
    void editingAnEmployeeKeepsListFiltersSeparateFromSubmittedFields() throws Exception {
        var target = person("finance2");
        String path = "/employees/" + target.getId();
        String dept = target.getDepartment().getId().toString();
        mvc.perform(post(path + "/assignment").with(csrf())
                        .param("fromKeyword", "a+b & %").param("fromRole", "FINANCE")
                        .param("fromDepartment", dept).param("fromEnabled", "true").param("page", "1")
                        .param("revision", String.valueOf(target.getRevision())).param("role", "EMPLOYEE")
                        .param("position", "工程师").param("departmentId", dept))
                .andExpect(redirectedUrl("/employees?keyword=a%2Bb%20%26%20%25&role=FINANCE&departmentId="
                        + dept + "&enabled=true&page=1"));
        assertThat(target.getRole()).isEqualTo(Role.EMPLOYEE);
    }

    @Test
    void formsAreIndependentAndReplayingTheOldProfileCannotRestoreFinance() throws Exception {
        var target = person("finance2");
        var path = "/employees/" + target.getId();
        var revision = String.valueOf(target.getRevision());
        var originalPassword = target.getPasswordHash();
        var oldPhone = target.getPhone();
        assertThat(page(path + "/edit")).contains("name=\"revision\"", "name=\"phone\"")
                .doesNotContain("name=\"role\"", "name=\"password\"", "name=\"enabled\"", "calendarAction");
        assertThat(page(path + "/edit?section=assignment")).contains("name=\"role\"", "name=\"position\"")
                .doesNotContain("name=\"email\"", "name=\"password\"", "name=\"enabled\"");
        people.updateAssignment(target.getId(), role(target, Role.EMPLOYEE), person("admin2").getId());
        employees.flush();
        String message = mvc.perform(post(path).with(csrf()).param("revision", revision)
                        .param("fullName", target.getFullName()).param("email", target.getEmail())
                        .param("phone", "13812345678").param("role", "FINANCE"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(message).contains("本次修改未保存", "13812345678", oldPhone, "核对后保存");
        assertThat(target.getPhone()).isEqualTo(oldPhone);
        assertThat(target.getRole()).isEqualTo(Role.EMPLOYEE);
        mvc.perform(post(path).with(csrf()).param("revision", String.valueOf(target.getRevision()))
                        .param("fullName", target.getFullName()).param("email", target.getEmail())
                        .param("phone", "13812345678").param("role", "ADMIN").param("enabled", "false")
                        .param("password", "ignoreMe").param("confirmPassword", "ignoreMe"))
                .andExpect(redirectedUrl("/employees"));
        assertThat(target.getPhone()).isEqualTo("13812345678");
        assertThat(target.getPasswordHash()).isEqualTo(originalPassword);
        assertThat(target.isEnabled()).isTrue();
        assertThat(target.getRole()).isEqualTo(Role.EMPLOYEE);
        assertThat(audit.findAll()).anySatisfy(entry ->
                assertThat(entry.getDetail()).contains("任职由", "财务专员", "普通员工"));
    }

    @Test
    void staleRolePasswordAndDisableCannotOverwriteANewerPhone() throws Exception {
        var e = person("lina");
        var admin = person("admin").getId();
        var old = EmployeeEdit.Profile.of(e);
        var oldRole = role(e, Role.FINANCE);
        var oldHash = e.getPasswordHash();
        e.setLastLoginAt(LocalDateTime.now());
        employees.flush();
        assertThat(e.getRevision()).isEqualTo(old.revision());
        people.updateProfile(e.getId(), new EmployeeEdit.Profile(old.fullName(), old.email(), "1234", old.revision()), admin);
        employees.flush();
        assertThatThrownBy(() -> people.updateProfile(e.getId(), old, admin)).hasMessageContaining("未保存");
        assertThatThrownBy(() -> people.updateAssignment(e.getId(), oldRole, admin)).hasMessageContaining("未保存");
        assertThatThrownBy(() -> people.resetPassword(e.getId(), admin, old.revision())).hasMessageContaining("未保存");
        assertThatThrownBy(() -> people.toggleEnabled(e.getId(), admin, true, "cancel", null, old.revision()))
                .hasMessageContaining("未保存");
        assertThat(e.isEnabled()).isTrue();
        assertThat(e.getPhone()).isEqualTo("1234");
        assertThat(e.getPasswordHash()).isEqualTo(oldHash);
        assertThat(e.getRole()).isEqualTo(Role.EMPLOYEE);
    }

    @Test
    void invalidOrMissingRevisionNeverDisablesOrAuthorizes() throws Exception {
        var e = person("zhangwei");
        var path = "/employees/" + e.getId();
        mvc.perform(post(path + "/toggle").with(csrf()).param("expectedEnabled", "true")).andExpect(status().isBadRequest());
        mvc.perform(post(path + "/reset-password").with(csrf())).andExpect(status().isBadRequest());
        mvc.perform(post(path + "/assignment").with(csrf()).param("role", "ADMIN").param("position", "主管")
                .param("departmentId", e.getDepartment().getId().toString())).andExpect(status().isOk());
        mvc.perform(post(path + "/assignment").with(csrf()).param("role", "bad-value").param("position", "主管")
                .param("revision", "broken").param("departmentId", "-1")).andExpect(status().isOk());
        assertThat(e.getRole()).isEqualTo(Role.EMPLOYEE);
        assertThat(e.isEnabled()).isTrue();
        assertThat(e.isPasswordChangeRequired()).isFalse();
    }

    @Test
    @WithUserDetails("hr")
    void hrCanAssignOrdinaryRolesButNotAdmins() throws Exception {
        var target = person("zhangwei");
        var path = "/employees/" + target.getId() + "/assignment";
        var department = target.getDepartment().getId().toString();
        var revision = String.valueOf(target.getRevision());
        var html = mvc.perform(post(path).with(csrf()).param("role", "ADMIN").param("revision", revision)
                        .param("departmentId", department).param("position", "工程师"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("人事专员不能创建或修改系统管理员账号");
        assertThat(target.getRole()).isEqualTo(Role.EMPLOYEE);
        mvc.perform(post(path).with(csrf()).param("role", "FINANCE").param("revision", revision)
                        .param("departmentId", department).param("position", "财务专员")
                        .param("fullName", "不得改写姓名").param("enabled", "false"))
                .andExpect(redirectedUrl("/employees"));
        assertThat(target.getRole()).isEqualTo(Role.FINANCE);
        assertThat(target.getFullName()).isEqualTo("张伟");
        assertThat(target.isEnabled()).isTrue();
    }

    @Test
    void lastHrIsShownBeforeDisableAndAlsoBlockedOnRoleChange() throws Exception {
        var admin = person("admin").getId();
        var first = person("hr");
        var second = person("hr2");
        assertThat(people.approvalPreview(first.getId(), admin).message()).contains(second.getFullName());
        people.toggleEnabled(first.getId(), admin);
        String path = "/employees/" + second.getId();
        assertThat(page(path + "/toggle")).contains("份在途申请将无法继续", "人事备案", "disabled");
        assertThat(page(path + "/edit?section=assignment")).contains("份在途申请将无法继续", "data-approval-impact");
        assertThatThrownBy(() -> people.updateAssignment(second.getId(), role(second, Role.EMPLOYEE), admin))
                .isInstanceOf(BusinessException.class).hasMessageContaining("人事备案");
        assertThat(second.getRole()).isEqualTo(Role.HR);
    }

    @Test
    void departmentPreviewAndSaveAgreeBeforeRemovingTheLastManager() throws Exception {
        var dept = person("lina").getDepartment();
        var path = "/departments/" + dept.getId() + "/impact";
        assertThat(page(path)).contains("在途申请将无法继续", "部门经理审批");
        assertThat(page(path + "?managerId=" + person("manager").getId())).contains("审批人充足");
        var form = departments.toForm(dept);
        form.setManagerId(null);
        form.setDelegateId(null);
        assertThatThrownBy(() -> departments.update(dept.getId(), form, person("admin").getId()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("在途申请将无法继续");
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentRemovalsCannotBothCountTheOtherHrAsBackup() throws Exception {
        var hr = List.of(person("hr"), person("hr2"));
        var actors = List.of(person("admin"), person("admin2"));
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var saves = List.of(0, 1).stream().map(i -> pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                var e = hr.get(i);
                try {
                    people.toggleEnabled(e.getId(), actors.get(i).getId(), true, null, null, e.getRevision());
                    return true;
                } catch (BusinessException error) {
                    assertThat(error).hasMessageContaining("在途申请");
                    return false;
                }
            })).toList();
            assertThat(saves.get(0).get(15, TimeUnit.SECONDS) ^ saves.get(1).get(15, TimeUnit.SECONDS)).isTrue();
            assertThat(employees.countByRoleAndEnabledTrue(Role.HR)).isEqualTo(1);
        } finally {
            for (var e : hr) {
                if (!person(e.getUsername()).isEnabled()) people.toggleEnabled(e.getId(), actors.getFirst().getId());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"manager", "finance", "zhangwei"})
    void nonManagersCannotAccessPreviewsOrWrites(String username) throws Exception {
        var user = new com.example.flowoa.security.OaUserDetails(person(username));
        var as = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(user);
        var target = person("lina");
        mvc.perform(get("/departments/" + target.getDepartment().getId() + "/impact").with(as))
                .andExpect(status().isForbidden());
        mvc.perform(post("/employees/" + target.getId() + "/assignment").with(as).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/employees/" + target.getId()).with(as).with(csrf())).andExpect(status().isForbidden());
    }
}
