package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.flowoa.config.CacheConfig;
import com.example.flowoa.domain.NotificationType;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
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
