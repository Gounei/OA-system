package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import com.example.flowoa.config.CacheConfig;
import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.ApprovalService;
import com.example.flowoa.service.AuditService;
import com.example.flowoa.service.CacheAdminService;
import com.example.flowoa.service.CacheNames;
import com.example.flowoa.service.DashboardService;
import com.example.flowoa.service.NotificationService;

@SpringBootTest(properties = {
        "spring.cache.type=redis",
        "spring.datasource.url=jdbc:h2:mem:redis_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
})
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "oa.redis.test", matches = "true")
class RedisRecoveryTests {
    @TempDir Path directory;
    private static int port;
    private Process redis;

    @DynamicPropertySource
    static void redisPort(DynamicPropertyRegistry properties) throws IOException {
        try (var socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        properties.add("spring.data.redis.port", () -> port);
    }

    private void start() throws IOException {
        redis = new ProcessBuilder("redis-server", "--bind", "127.0.0.1", "--port", String.valueOf(port),
                "--dir", directory.toString(), "--appendonly", "no", "--save", "900", "1")
                .redirectErrorStream(true).redirectOutput(directory.resolve("redis.log").toFile()).start();
        await().atMost(Duration.ofSeconds(5)).until(() -> {
            try (var ignored = new Socket("127.0.0.1", port)) {
                return redis.isAlive();
            } catch (IOException ex) {
                return false;
            }
        });
    }

    @AfterEach
    void stop() throws InterruptedException {
        if (redis == null || !redis.isAlive()) return;
        redis.destroy();
        if (!redis.waitFor(5, TimeUnit.SECONDS)) redis.destroyForcibly().waitFor();
    }

    @Test
    void monthlyStatsExpireAtCalendarBoundary(@Autowired DashboardService dashboard,
                                                @Autowired EmployeeRepository employees) throws Exception {
        start();
        YearMonth month = YearMonth.now();
        for (String name : java.util.List.of("finance", "zhangwei")) {
            var user = new OaUserDetails(employees.findByUsername(name).orElseThrow());
            long original = dashboard.stats(user, month).getMonthlyNew();
            assertThat(original).isPositive();
            var next = dashboard.stats(user, month.plusMonths(1));
            assertThat(next.getMonthlyNew()).isZero();
            assertThat(next.getMonthlyApproved()).isZero();
            assertThat(next.getMonthlyApprovedAmount()).isZero();
            assertThat(dashboard.stats(user, month).getMonthlyNew()).isEqualTo(original);
        }
    }

    @Test
    void transactionKeepsOtherEmployeesCachedAndDefersEvictionUntilCommit(
            @Autowired NotificationService notifications, @Autowired EmployeeRepository employees,
            @Autowired TransactionTemplate tx, @Autowired StringRedisTemplate template) throws Exception {
        start();
        var target = employees.findByUsername("lina").orElseThrow();
        var other = employees.findByUsername("finance").orElseThrow();
        var before = notifications.unreadCount(target.getId());
        notifications.unreadCount(other.getId());
        String prefix = CacheConfig.KEY_PREFIX + CacheNames.UNREAD_COUNTS + "::";
        tx.executeWithoutResult(status -> {
            for (int i = 0; i < 2; i++) {
                notifications.notifyEmployee(target, "日程更新", "日程已变更", NotificationType.SYSTEM, "/calendar");
            }
            assertThat(template.hasKey(prefix + target.getId())).isTrue();
        });
        assertThat(template.hasKey(prefix + target.getId())).isFalse();
        assertThat(template.hasKey(prefix + other.getId())).isTrue();
        assertThat(notifications.unreadCount(target.getId())).isEqualTo(before + 2);
    }

    @Test
    void tc19FinalApprovalSurvivesRedisRestartWithOldCounts(
            @Autowired EmployeeRepository employees, @Autowired ApplicationService applications,
            @Autowired ApprovalService approvals, @Autowired NotificationService notifications,
            @Autowired DashboardService dashboard, @Autowired StringRedisTemplate template) throws Exception {
        start();
        var owner = employees.findByUsername("zhangwei").orElseThrow().getId();
        var manager = employees.findByUsername("manager").orElseThrow().getId();
        var finance = new OaUserDetails(employees.findByUsername("finance").orElseThrow());
        var actor = finance.getId();
        var form = new ApplicationForm();
        form.setType(ApplicationType.EXPENSE);
        form.setTitle("离线期间报销");
        form.setReason("客户项目现场交通");
        form.setAmount(new BigDecimal("45.00"));
        form.setSubmissionId(UUID.randomUUID());
        var id = applications.submit(owner, form);
        approvals.decide(applications.detail(id, manager).getActionableTaskId(), manager, "approve", "");
        var last = applications.detail(id, actor).getActionableTaskId();
        var month = YearMonth.now();
        var original = dashboard.stats(finance, month);
        long pending = approvals.pendingCount(actor);
        long unread = notifications.unreadCount(actor);
        var pendingKey = CacheConfig.KEY_PREFIX + CacheNames.PENDING_COUNTS + "::" + actor;
        var unreadKey = CacheConfig.KEY_PREFIX + CacheNames.UNREAD_COUNTS + "::" + actor;
        var summaryKey = CacheConfig.KEY_PREFIX + CacheNames.DASHBOARD + "::" + CacheNames.dashboard(null, month);
        assertThat(unread).isPositive();
        assertThat(template.hasKey(summaryKey)).isTrue();

        stop();
        approvals.decide(last, actor, "approve", "核算通过");
        notifications.markAllRead(actor);
        assertThat(applications.detail(id, owner).getApplication().getStatus()).isEqualTo(ApplicationStatus.APPROVED);
        assertThat(approvals.pendingCount(actor)).isEqualTo(pending - 1);
        assertThat(notifications.unreadCount(actor)).isZero();

        // 直接读取恢复的旧快照，再通过业务查询触发恢复。检查读到的新值也已回填缓存。
        start();
        await().atMost(Duration.ofSeconds(10)).ignoreExceptions().untilAsserted(() -> {
            assertThat(template.opsForValue().get(pendingKey)).isEqualTo(Long.toString(pending));
            assertThat(template.opsForValue().get(unreadKey)).isEqualTo(Long.toString(unread));
            assertThat(template.hasKey(summaryKey)).isTrue();
        });
        await().atMost(Duration.ofSeconds(15)).ignoreExceptions().untilAsserted(() -> {
            assertThat(approvals.pendingCount(actor)).isEqualTo(pending - 1);
            assertThat(template.opsForValue().get(pendingKey)).isEqualTo(Long.toString(pending - 1));
        });
        assertThat(approvals.pending(actor, 0, form.getTitle())).isEmpty();
        assertThat(notifications.unreadCount(actor)).isZero();
        assertThat(template.opsForValue().get(unreadKey)).isEqualTo("0");
        var refreshed = dashboard.stats(finance, month);
        assertThat(refreshed.getMonthlyApproved()).isEqualTo(original.getMonthlyApproved() + 1);
        assertThat(refreshed.getMonthlyApprovedAmount())
                .isEqualByComparingTo(original.getMonthlyApprovedAmount().add(form.getAmount()));
        assertThat(template.hasKey(summaryKey)).isTrue();
    }

    @Test
    @WithUserDetails("admin")
    void tc36CacheClearHasAnAuditedScopeAndOfflineAttemptsFail(
            @Autowired WebApplicationContext context, @Autowired EmployeeRepository employees,
            @Autowired ApprovalService approvals, @Autowired ApprovalApplicationRepository applications,
            @Autowired NotificationService notifications, @Autowired AuditService audit,
            @Autowired StringRedisTemplate template) throws Exception {
        start();
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var manager = employees.findByUsername("manager").orElseThrow().getId();
        var admin = employees.findByUsername("admin").orElseThrow();
        var before = applications.findAll().stream().map(a -> a.getId()).toList();
        var handled = approvals.history(manager, 0).stream().map(task -> task.getId()).toList();
        assertThat(before).isNotEmpty();
        assertThat(handled).isNotEmpty();
        var pending = approvals.pendingCount(manager);
        var pendingKey = CacheConfig.KEY_PREFIX + CacheNames.PENDING_COUNTS + "::" + manager;
        var unreadKey = CacheConfig.KEY_PREFIX + CacheNames.UNREAD_COUNTS + "::" + manager;
        notifications.unreadCount(manager);
        template.opsForValue().set("other:counter", "42");
        assertThat(template.hasKey(pendingKey)).isTrue();
        assertThat(template.hasKey(unreadKey)).isTrue();
        String single = "/admin/cache/" + CacheNames.PENDING_COUNTS + "/clear";
        String all = "/admin/cache/clear-all";
        mvc.perform(post(single).with(csrf())).andExpect(redirectedUrl("/admin/cache"))
                .andExpect(flash().attributeExists("success"));
        assertThat(template.hasKey(pendingKey)).isFalse();
        assertThat(template.hasKey(unreadKey)).isTrue();
        assertThat(approvals.pendingCount(manager)).isEqualTo(pending);
        assertThat(template.hasKey(pendingKey)).isTrue();

        mvc.perform(post(all).with(csrf())).andExpect(redirectedUrl("/admin/cache"))
                .andExpect(flash().attributeExists("success"));
        assertThat(template.hasKey(pendingKey)).isFalse();
        assertThat(template.hasKey(unreadKey)).isFalse();
        assertThat(template.opsForValue().get("other:counter")).isEqualTo("42");
        var page = mvc.perform(get("/audit").param("keyword", admin.getFullName()).param("action", "清空缓存"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains(admin.getFullName(), "共 2 条审计记录", CacheNames.PENDING_COUNTS, "全部业务缓存");
        var logs = audit.search(admin.getFullName(), "清空缓存", 0).getContent();
        assertThat(logs).hasSize(2).allSatisfy(log -> {
            assertThat(log.getActor().getId()).isEqualTo(admin.getId());
            assertThat(log.getTargetType()).isEqualTo("缓存");
            assertThat(log.getCreatedAt()).isNotNull();
        });
        assertThat(logs).anyMatch(log -> log.getDetail().contains(CacheNames.PENDING_COUNTS))
                .anyMatch(log -> log.getDetail().contains("全部业务缓存"));

        stop();
        for (var path : java.util.List.of(single, all)) {
            var failure = mvc.perform(post(path).with(csrf()).header("Referer", "/admin/cache"))
                    .andExpect(redirectedUrl("/admin/cache"))
                    .andExpect(flash().attribute("error", containsString("缓存服务暂不可用"))).andReturn();
            assertThat(failure.getFlashMap().containsKey("success")).isFalse();
        }
        assertThat(audit.search(admin.getFullName(), "清空缓存", 0).getTotalElements()).isEqualTo(2);
        assertThat(applications.findAll()).extracting(a -> a.getId()).containsExactlyInAnyOrderElementsOf(before);
        assertThat(approvals.history(manager, 0).getContent()).extracting(t -> t.getId()).containsExactlyElementsOf(handled);

        // 等待缓存管理器恢复，避免让共用 Spring 上下文的下一项测试落入退避期。
        start();
        await().atMost(Duration.ofSeconds(12)).ignoreExceptions().untilAsserted(() -> {
            assertThat(approvals.pendingCount(manager)).isEqualTo(pending);
            assertThat(template.hasKey(pendingKey)).isTrue();
        });
    }

    @Test
    void personalEvictionAndRecoveryWithStaleSnapshot(@Autowired NotificationService notifications,
            @Autowired EmployeeRepository employees, @Autowired StringRedisTemplate template,
            @Autowired CacheAdminService admin) throws Exception {
        start();
        Long a = employees.findByUsername("manager").orElseThrow().getId();
        Long b = employees.findByUsername("manager2").orElseThrow().getId();
        String prefix = CacheConfig.KEY_PREFIX + CacheNames.UNREAD_COUNTS + "::";
        assertThat(notifications.unreadCount(a)).isPositive();
        assertThat(notifications.unreadCount(b)).isPositive();
        template.opsForValue().set("unrelated", "ok");
        notifications.markAllRead(a);
        assertThat(template.hasKey(prefix + a)).isFalse();
        assertThat(template.hasKey(prefix + b)).isTrue();
        assertThat(admin.overview().isOnline()).isTrue();

        stop();
        long started = System.nanoTime();
        notifications.markAllRead(b);
        for (int i = 0; i < 5; i++) assertThat(notifications.unreadCount(b)).isZero();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));

        start();
        await().atMost(Duration.ofSeconds(10)).ignoreExceptions().until(() -> template.hasKey(prefix + b));
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(notifications.unreadCount(b)).isZero();
            assertThat(template.opsForValue().get(prefix + b)).isEqualTo("0");
        });
        assertThat(template.opsForValue().get("unrelated")).isEqualTo("ok");
    }
}
