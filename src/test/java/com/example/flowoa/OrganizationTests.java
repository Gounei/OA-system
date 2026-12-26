package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.dto.ContactForm;
import com.example.flowoa.dto.DepartmentForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.service.ApprovalRouting;
import com.example.flowoa.service.ContactService;
import com.example.flowoa.service.DepartmentService;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:organization;MODE=MySQL;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@Transactional
class OrganizationTests {
    @Autowired DepartmentService service;
    @Autowired DepartmentRepository departments;
    @Autowired EmployeeRepository employees;
    @Autowired ContactService contacts;
    @SpyBean ApprovalRouting routing;
    private MockMvc mvc;
    private Long admin;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = user("admin");
    }

    private Long user(String username) {
        return employees.findByUsername(username).orElseThrow().getId();
    }

    private Long unit(String code) {
        return departments.findByCode(code).orElseThrow().getId();
    }

    private Long create(String code, Long parent) {
        var form = new DepartmentForm();
        form.setCode(code);
        form.setName(code + "组");
        form.setParentId(parent);
        return service.create(form, admin);
    }

    private DepartmentForm edit(Long id) {
        return service.toForm(service.getById(id));
    }

    private void move(Long id, Long parent) {
        var form = edit(id);
        form.setParentId(parent);
        service.update(id, form, admin);
    }

    @Test
    void treePathsMoveTogetherWhileOnlyLeadChangesTriggerRerouting() {
        var top = unit("TECH");
        var child = create("QA", top);
        var leaf = create("AUTO", child);
        assertThat(service.tree().subtree(top)).containsExactly(top, child, leaf);
        assertThat(service.options()).extracting(o -> o.getName()).contains("技术部 / QA组 / AUTO组");
        var newTop = unit("PROD");
        move(child, newTop);
        assertThat(service.tree().subtree(top)).containsExactly(top);
        assertThat(service.tree().require(leaf).path()).isEqualTo("产品部 / QA组 / AUTO组");
        move(child, null);
        assertThat(service.tree().require(leaf).path()).isEqualTo("QA组 / AUTO组");
        verify(routing, never()).onDepartmentChange(child);
        var leads = edit(child);
        leads.setManagerId(user("manager"));
        service.update(child, leads, admin);
        verify(routing).onDepartmentChange(child);
    }

    @Test
    void rejectMissingParentsCyclesNonLeafDeletionAndStaleUpdates() {
        var root = create("OPS", null);
        var sub = create("OPSDEV", root);
        var leaf = create("OPSQA", sub);
        assertThatThrownBy(() -> move(sub, sub)).hasMessageContaining("本部门");
        assertThatThrownBy(() -> move(root, leaf)).hasMessageContaining("下级");
        assertThatThrownBy(() -> move(leaf, Long.MAX_VALUE)).hasMessageContaining("不存在");
        assertThatThrownBy(() -> service.delete(root, admin, edit(root).getRevision())).hasMessageContaining("下级");
        var stale = edit(leaf);
        move(leaf, root);
        departments.flush();
        assertThatThrownBy(() -> service.update(leaf, stale, admin)).hasMessageContaining("已更新");
        assertThatThrownBy(() -> service.delete(leaf, admin, stale.getRevision())).hasMessageContaining("已更新");
        assertThat(service.tree().require(leaf).path()).isEqualTo("OPS组 / OPSQA组");
    }

    @Test
    @WithUserDetails("hr")
    void hrSeesHierarchyAndCanReparentThroughServerRenderedForm() throws Exception {
        var root = unit("TECH");
        var child = create("DEV", root);
        var leaf = create("WEB", child);
        String html = mvc.perform(get("/departments")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("技术部 / DEV组 / WEB组", "新增下级", "全部收起");
        String options = mvc.perform(get("/departments/" + child + "/edit"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(options).contains("name=\"revision\"", "name=\"parentId\"", "技术部")
                .doesNotContain("技术部 / DEV组", "WEB组");
        String add = mvc.perform(get("/departments/new").param("parentId", child.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(add).contains("技术部 / DEV组", "selected=\"selected\"");
        mvc.perform(post("/departments/" + child).with(csrf()).param("name", "开发中心").param("code", "DEV")
                        .param("revision", edit(child).getRevision().toString()).param("parentId", unit("FIN").toString()))
                .andExpect(redirectedUrl("/departments"));
        assertThat(service.tree().require(leaf).path()).isEqualTo("财务部 / 开发中心 / WEB组");
    }

    @Test
    @WithUserDetails("zhangwei")
    void descendantsAreOptInForDirectoryOnlyAndPartnerSharingStaysLocal() throws Exception {
        var top = unit("TECH");
        move(unit("PROD"), top);
        move(unit("MKT"), unit("PROD"));
        var direct = mvc.perform(get("/contacts").param("dept", top.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(direct).contains("包含下级", "张伟", "技术部 / 产品部 / 市场部").doesNotContain("lina@flowoa.local");
        var tree = mvc.perform(get("/contacts").param("dept", top.toString()).param("includeChildren", "true")
                        .param("keyword", "李娜")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(tree).contains("lina@flowoa.local", "name=\"includeChildren\"").doesNotContain("zhangwei@flowoa.local");
        var contact = new ContactForm();
        contact.setDirection("upstream");
        contact.setVisibility("DEPARTMENT");
        contact.setCompany("仅市场部共享");
        contact.setName("李经理");
        contact.setPhone("13800138000");
        contacts.save(user("lina"), null, contact);
        var partners = mvc.perform(get("/contacts").param("group", "upstream").param("dept", top.toString())
                        .param("includeChildren", "true")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(partners).doesNotContain("仅市场部共享");
        mvc.perform(get("/departments")).andExpect(status().isForbidden());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentOpposingMovesCannotCreateCycle() throws Exception {
        Long a = create("UNITA", null);
        Long b = create("UNITB", null);
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var requests = List.of(a, b).stream().map(id -> pool.submit(() -> {
                var form = edit(id);
                form.setParentId(a.equals(id) ? b : a);
                barrier.await(5, TimeUnit.SECONDS);
                try {
                    service.update(id, form, admin);
                    return "已保存";
                } catch (BusinessException ex) {
                    return ex.getMessage();
                }
            })).toList();
            assertThat(List.of(requests.getFirst().get(10, TimeUnit.SECONDS), requests.getLast().get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("已保存", "不能将本部门或其下级设为上级部门");
        }
        var tree = service.tree();
        assertThat(tree.require(a).depth() + tree.require(b).depth()).isEqualTo(1);
    }
}
