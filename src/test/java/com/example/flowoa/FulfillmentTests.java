package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.domain.*;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ExecutionService;
import com.example.flowoa.service.FulfillmentService;
import com.example.flowoa.service.FulfillmentService.Progress;
import com.example.flowoa.service.PaymentService;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@WithUserDetails("zhangwei")
class FulfillmentTests {
    @Autowired private FulfillmentService fulfillment;
    @Autowired private ApplicationService service;
    @Autowired private ExecutionService execution;
    @Autowired private PaymentService payments;
    @Autowired private EmployeeRepository employees;
    @Autowired private ApprovalApplicationRepository applications;
    @Autowired private ApprovalTaskRepository tasks;
    private MockMvc mvc;

    @BeforeEach
    void setup(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private Employee employee(String name) {
        return employees.findByUsername(name).orElseThrow();
    }

    private ApprovalApplication approved(ApplicationType type, String data) {
        var app = new ApprovalApplication();
        app.setApplicant(employee("zhangwei"));
        app.setApplicationNo("FUL-" + UUID.randomUUID().toString().substring(0, 12));
        app.setType(type);
        app.setTitle("办理核验" + type.getLabel());
        app.setReason("核对审批和实际办理结果");
        if (type.requiresAmount()) app.setAmount(BigDecimal.TEN);
        app.setBusinessData(data);
        app.setStatus(ApplicationStatus.APPROVED);
        app.setPriority(Priority.NORMAL);
        app.setTotalSteps(1);
        app.setCompletedAt(LocalDateTime.now());
        return applications.saveAndFlush(app);
    }

    private String page(String url) throws Exception {
        return mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void approvalIsSeparateFromPaymentAndMissingHistoryIsExplicit() throws Exception {
        var missing = approved(ApplicationType.EXPENSE, null);
        var pending = approved(ApplicationType.EXPENSE, "{}");
        pending.setStatus(ApplicationStatus.PENDING);
        var trip = approved(ApplicationType.TRIP, "{}");
        var bill = approved(ApplicationType.EXPENSE, "{}");
        bill.setTripId(trip.getId());
        var summary = fulfillment.summarize(List.of(pending, trip, bill, missing));
        assertThat(summary).containsOnlyKeys(missing.getId(), bill.getId())
                .containsEntry(missing.getId(), new Progress("历史付款待核实", false, true))
                .containsEntry(bill.getId(), new Progress("待登记回执", false, false));
        assertThat(page("/applications?keyword=" + missing.getApplicationNo()))
                .contains("审批进度", "办理进度", "已通过", "历史付款待核实");
        assertThat(page("/applications/" + trip.getId())).contains("关联报销", "待登记回执");
        payments.register(employee("finance").getId(), missing.getId(), "FUL-PAY-01");
        assertThat(page("/applications/" + missing.getId())).contains("已付款", "FUL-PAY-01")
                .doesNotContain("历史付款待核实");
    }

    @Test
    void listAndLedgerMatchDetailForMultipleLinesAndPartialStamping() throws Exception {
        var order = approved(ApplicationType.PROCUREMENT, """
                {"lines":[{"item":"电脑","quantity":"3"},{"item":"键盘","quantity":"1"}]}
                """);
        var seal = approved(ApplicationType.SEAL, """
                {"category":"公章","copies":"2","document":"V1"}
                """);
        var oldOrder = approved(ApplicationType.PROCUREMENT, null);
        var all = List.of(order, seal, oldOrder);
        assertThat(fulfillment.summarize(all))
                .containsEntry(oldOrder.getId(), new Progress("缺少办理明细", false, true))
                .containsEntry(order.getId(), new Progress("待收货", false, false))
                .containsEntry(seal.getId(), new Progress("待用印", false, false));
        var owner = employee("zhangwei").getId();
        var custodian = employee("admin").getId();
        execution.register(owner, order.getId(), 0, 3, "B1", null);
        execution.register(custodian, seal.getId(), 0, 1, "A1", "V1");
        assertThat(fulfillment.summarize(all))
                .containsEntry(order.getId(), new Progress("部分到货", false, false))
                .containsEntry(seal.getId(), new Progress("部分用印", false, false));
        assertThat(page("/applications/ledger")).contains("部分到货", "缺少办理明细");
        assertThat(page("/applications/ledger?seal=true")).contains("部分用印");
        execution.register(owner, order.getId(), 1, 1, "B2", null);
        execution.register(custodian, seal.getId(), 0, 1, "A2", "V1");
        assertThat(fulfillment.summarize(all))
                .containsEntry(order.getId(), new Progress("全部到货", true, false))
                .containsEntry(seal.getId(), new Progress("已用印", true, false));
        assertThat(page("/applications/" + order.getId())).contains("办理进度", "全部到货");
        assertThat(page("/applications/" + seal.getId())).contains("办理进度", "已用印");
    }

    @Test
    @WithUserDetails("finance")
    void paymentQueueDoesNotGrantAccessToUnrelatedOrCancelledTasks() throws Exception {
        var bill = approved(ApplicationType.EXPENSE, null);
        var finance = employee("finance");
        var task = new ApprovalTask();
        task.setApplication(bill);
        task.setStepOrder(1);
        task.setStepName("财务审批");
        task.setApproverRole(Role.FINANCE);
        task.setApprover(finance);
        task.setStatus(TaskStatus.CANCELLED);
        tasks.saveAndFlush(task);
        var queue = "/payments?keyword=" + bill.getApplicationNo();
        var detail = "/applications/" + bill.getId();
        assertThat(page(queue)).contains("历史付款待核实").doesNotContain("核对原单", "href=\"" + detail + "?source=payments");
        assertThatThrownBy(() -> service.detail(bill.getId(), finance.getId())).isInstanceOf(BusinessException.class);
        task.setStatus(TaskStatus.APPROVED);
        task.setHandledAt(LocalDateTime.now());
        assertThat(page(queue)).contains("核对原单", "href=\"" + detail + "?source=payments");
        assertThat(service.detail(bill.getId(), finance.getId()).isCanReadFiles()).isFalse();
        payments.register(finance.getId(), bill.getId(), "FUL-PAY-02");
        assertThat(page(queue + "&paid=true")).contains("核对原单", "FUL-PAY-02").doesNotContain("历史付款待核实");
        assertThat(page(detail)).contains("进入付款台账", "paid=true");
    }
}
