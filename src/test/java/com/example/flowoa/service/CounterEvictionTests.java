package com.example.flowoa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.EventForm;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;

@SpringBootTest(properties = {
        "spring.cache.type=simple",
        "spring.datasource.url=jdbc:h2:mem:counter-eviction;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
})
@ActiveProfiles("test")
class CounterEvictionTests {
    @Autowired EmployeeRepository employees;
    @Autowired CacheManager caches;
    @Autowired NotificationService notifications;
    @Autowired ApplicationService applications;
    @Autowired ApprovalService approvals;
    @Autowired DashboardService dashboard;
    @Autowired EventService events;
    @Autowired TransactionTemplate transactions;

    private OaUserDetails user(String name) {
        return new OaUserDetails(employees.findByUsername(name).orElseThrow());
    }

    private Long submit(Long applicant) {
        var form = new ApplicationForm();
        form.setType(ApplicationType.EXPENSE);
        form.setSubmissionId(UUID.randomUUID());
        form.setTitle("差旅费用报销");
        form.setAmount(new BigDecimal("28.00"));
        form.setReason("客户现场差旅交通费用");
        return applications.submit(applicant, form);
    }

    @Test
    void oneFailedEvictionDoesNotSkipOtherKeysOrCrossMonthDashboardCounts() {
        var manager = mock(CacheManager.class);
        var unread = mock(Cache.class);
        var pending = mock(Cache.class);
        var stats = mock(Cache.class);
        when(manager.getCache(CacheNames.UNREAD_COUNTS)).thenReturn(unread);
        when(manager.getCache(CacheNames.PENDING_COUNTS)).thenReturn(pending);
        when(manager.getCache(CacheNames.DASHBOARD)).thenReturn(stats);
        doThrow(new IllegalStateException("测试失效异常")).when(unread).evict(1L);
        var batch = new CounterEvictions(manager);
        var now = YearMonth.now();
        var previous = now.minusMonths(1);
        transactions.executeWithoutResult(tx -> {
            batch.unread(1L);
            batch.unread(2L);
            batch.unread(2L);
            batch.pending(3L);
            batch.dashboard(4L, previous.atEndOfMonth().atTime(23, 59));
        });
        verify(unread).evict(1L);
        verify(unread).evict(2L);
        verify(pending).evict(3L);
        for (var month : List.of(previous, now)) {
            verify(stats).evict(CacheNames.dashboard(null, month));
            verify(stats).evict(CacheNames.dashboard(4L, month));
        }
    }

    @Test
    void personalEventKeepsCountsAndOnlyInvitedOrRemovedEmployeesLoseTheirCache() {
        var owner = user("zhangwei").getId();
        var guest = user("hr").getId();
        var other = user("manager").getId();
        var unread = caches.getCache(CacheNames.UNREAD_COUNTS);
        var day = LocalDate.now().plusDays(60);
        var form = new EventForm();
        form.setTitle("整理资料");
        form.setStartDate(day);
        form.setEndDate(day);
        form.setStartTime("09:00");
        form.setEndTime("10:00");
        List.of(owner, guest, other).forEach(notifications::unreadCount);
        var id = events.save(owner, null, form);
        for (var person : List.of(owner, guest, other)) assertThat(unread.get(person)).isNotNull();

        var invite = events.edit(id, owner);
        invite.setInviteParticipants(true);
        invite.setGuestIds(List.of(guest));
        transactions.executeWithoutResult(tx -> {
            events.save(owner, id, invite);
            assertThat(unread.get(guest)).isNotNull();
            tx.setRollbackOnly();
        });
        assertThat(unread.get(guest)).isNotNull();
        events.save(owner, id, invite);
        assertThat(unread.get(guest)).isNull();
        notifications.unreadCount(guest);

        var remove = events.edit(id, owner);
        remove.setGuestIds(List.of());
        events.save(owner, id, remove);
        assertThat(unread.get(guest)).isNull();
        assertThat(unread.get(other)).isNotNull();
        assertThat(unread.get(owner)).isNotNull();
    }

    @Test
    void approvalRefreshesBothPoolMembersEvenAfterReadingAndDeletingNotifications() {
        var owner = user("zhangwei");
        var manager = user("manager");
        var first = user("finance").getId();
        var second = user("finance2").getId();
        var month = YearMonth.now();
        var company = user("admin");
        var total = dashboard.stats(company, month).getTotalApplications();
        var personal = dashboard.stats(owner, month).getTotalApplications();
        var unrelated = dashboard.stats(manager, month);
        var pending = approvals.pendingCount(manager.getId());
        var baseline = approvals.pendingCount(second);
        var firstPending = approvals.pendingCount(first);
        var id = submit(owner.getId());
        assertThat(dashboard.stats(owner, month).getTotalApplications()).isEqualTo(personal + 1);
        assertThat(dashboard.stats(company, month).getTotalApplications()).isEqualTo(total + 1);
        assertThat(approvals.pendingCount(manager.getId())).isEqualTo(pending + 1);
        var companySnapshot = dashboard.stats(company, month);
        approvals.decide(applications.detail(id, manager.getId()).getActionableTaskId(), manager.getId(), "approve", "");
        assertThat(approvals.pendingCount(manager.getId())).isEqualTo(pending);
        assertThat(approvals.pendingCount(first)).isEqualTo(firstPending + 1);
        assertThat(approvals.pendingCount(second)).isEqualTo(baseline + 1);
        assertThat(dashboard.stats(company, month)).isSameAs(companySnapshot);

        notifications.markAllRead(second);
        notifications.clearRead(second);
        approvals.decide(applications.detail(id, first).getActionableTaskId(), first, "approve", "");
        assertThat(approvals.pendingCount(first)).isEqualTo(firstPending);
        assertThat(approvals.pendingCount(second)).isEqualTo(baseline);
        assertThat(dashboard.stats(company, month).getApprovedApplications())
                .isEqualTo(companySnapshot.getApprovedApplications() + 1);
        assertThat(dashboard.stats(manager, month)).isSameAs(unrelated);
    }

    @Test
    void preSignaturePausesAndRestoresOriginalAssigneeThenWithdrawalCancelsPending() {
        var owner = user("zhangwei").getId();
        var manager = user("manager").getId();
        var extra = user("hr").getId();
        var managerPending = approvals.pendingCount(manager);
        var extraPending = approvals.pendingCount(extra);
        var id = submit(owner);
        var step = applications.detail(id, manager).getActionableTaskId();
        assertThat(approvals.pendingCount(manager)).isEqualTo(managerPending + 1);
        approvals.addSigner(step, manager, extra, "BEFORE", "请先确认费用政策");
        assertThat(approvals.pendingCount(manager)).isEqualTo(managerPending);
        assertThat(approvals.pendingCount(extra)).isEqualTo(extraPending + 1);
        approvals.decide(applications.detail(id, extra).getActionableTaskId(), extra, "approve", "");
        assertThat(approvals.pendingCount(extra)).isEqualTo(extraPending);
        assertThat(approvals.pendingCount(manager)).isEqualTo(managerPending + 1);
        applications.withdraw(id, owner);
        assertThat(approvals.pendingCount(manager)).isEqualTo(managerPending);
    }
}
