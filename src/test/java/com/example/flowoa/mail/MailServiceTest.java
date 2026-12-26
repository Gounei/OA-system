package com.example.flowoa.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

class MailServiceTest {
    private MockEnvironment demo() {
        var env = new MockEnvironment().withProperty("oa.mail.enabled", "true").withProperty("oa.mail.auto-start", "true")
                .withProperty("server.address", "127.0.0.1")
                .withProperty("spring.datasource.url", "jdbc:h2:file:./data/flowoa;MODE=MySQL");
        env.setDefaultProfiles("demo");
        return env;
    }

    @Test
    void autoStartIsOnlyForAnExplicitlyEnabledLoopbackDemo() {
        assertThat(MailSettings.from(demo()).local()).isTrue();
        assertThat(MailSettings.from(new MockEnvironment())).isEqualTo(MailSettings.OFF);
        for (String profile : new String[]{"prod", "mysql", "test"}) {
            var env = demo();
            env.setActiveProfiles("demo", profile);
            assertThat(MailSettings.from(env)).isEqualTo(MailSettings.OFF);
        }
        assertThat(MailSettings.from(demo().withProperty("oa.mail.enabled", "false"))).isEqualTo(MailSettings.OFF);
        assertThat(MailSettings.from(demo().withProperty("server.address", "0.0.0.0"))).isEqualTo(MailSettings.OFF);
        assertThat(MailSettings.from(demo().withProperty("spring.datasource.url", "jdbc:mysql://localhost/db")))
                .isEqualTo(MailSettings.OFF);
    }

    @Test
    void malformedSwitchesLeaveOaRunningWithoutLaunchingDocker() {
        for (String key : new String[]{"oa.mail.enabled", "oa.mail.auto-start"}) {
            var service = new MailService(demo().withProperty(key, "malformed"));
            service.start();
            assertThat(service.status()).isEqualTo(new MailService.Status("unavailable", "invalid", ""));
        }
    }

    @Test
    void externalServiceRequiresExplicitHttpsAndDoesNotFallBackToLocal() {
        var env = demo().withProperty("oa.mail.endpoint", "https://mail.example.org")
                .withProperty("oa.mail.domain", "example.org");
        assertThatThrownBy(() -> MailSettings.from(env)).isInstanceOf(IllegalArgumentException.class);
        env.setActiveProfiles("prod");
        env.setProperty("oa.mail.auto-start", "false");
        var external = MailSettings.from(env);
        assertThat(external.local()).isFalse();
        assertThat(external.mode()).isEqualTo("external");
        assertThat(external.domain()).isEqualTo("example.org");
        for (String endpoint : new String[]{"", "http://mail.example.org", "https://user:pass@mail.example.org",
                "https://mail.example.org?token=secret", "https://mail.example.org/admin", "https://mail.example.org:65536"}) {
            var service = new MailService(env.withProperty("oa.mail.endpoint", endpoint));
            service.start();
            assertThat(service.status()).isEqualTo(new MailService.Status("unavailable", "invalid", ""));
        }
    }

    @Test
    void readinessRequiresMailCapabilityAndTheCorrectApiOrigin() throws Exception {
        var origin = MailSettings.LOCAL_ENDPOINT;
        var session = """
                {"capabilities":{"urn:ietf:params:jmap:mail":{}},"apiUrl":"https://127.0.0.1:18443/jmap/"}
                """;
        assertThat(MailService.supportsMail(session, origin)).isTrue();
        assertThat(MailService.supportsMail(session.replace("mail", "core"), origin)).isFalse();
        assertThat(MailService.supportsMail(session.replace("127.0.0.1", "elsewhere.test"), origin)).isFalse();
        assertThat(MailService.supportsMail("{}", origin)).isFalse();
    }

    @Test
    void existingRunningInstanceIsObservedWithoutRestartOrStop(@TempDir Path directory) throws Exception {
        var docker = mock(MailDocker.class);
        when(docker.compose(any(String[].class))).thenReturn("mail|running|" + directory + "\ngateway|running|" + directory);
        try (var server = new LocalMailServer(directory, docker)) {
            server.start();
        }
        verify(docker).ensureLocalEngine();
        verify(docker).compose(eq("ps"), eq("-a"), eq("--format"), anyString());
        verifyNoMoreInteractions(docker);
    }

    @Test
    void neverTakesOverAForeignOrPartiallyRunningProject(@TempDir Path directory) throws Exception {
        for (String rows : new String[]{"mail|exited|/other", "mail|running|" + directory}) {
            var docker = mock(MailDocker.class);
            when(docker.compose(any(String[].class))).thenReturn(rows);
            try (var server = new LocalMailServer(directory, docker)) {
                assertThatThrownBy(server::start).isInstanceOf(IOException.class);
            }
            verify(docker).ensureLocalEngine();
            verify(docker).compose(eq("ps"), eq("-a"), eq("--format"), anyString());
            verifyNoMoreInteractions(docker);
        }
    }
}
