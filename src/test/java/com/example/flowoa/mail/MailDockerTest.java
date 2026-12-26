package com.example.flowoa.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class MailDockerTest {
    @TempDir Path directory;

    @Test
    void acceptsOnlyLocalSocketAddresses() {
        assertThat(MailDocker.isLocal("unix:///var/run/docker.sock")).isTrue();
        assertThat(MailDocker.isLocal("npipe:////./pipe/dockerDesktopLinuxEngine")).isTrue();
        for (String host : new String[]{"tcp://127.0.0.1:2375", "ssh://test@cloud", "unix://cloud/docker.sock",
                "unix:////cloud/share", "npipe:////remote/pipe/docker_engine", "unix:///tmp/a\nidentity", ""}) {
            assertThat(MailDocker.isLocal(host)).as(host).isFalse();
        }
    }

    @Test
    void refusesRemoteOverrideBeforeStartingAnyCommand() {
        var docker = new MailDocker(directory, "must-not-run", Map.of("DOCKER_HOST", "ssh://cloud"));
        assertThatThrownBy(docker::ensureLocalEngine).isInstanceOf(IOException.class).hasMessageContaining("本机 Docker 套接字");
        assertThatThrownBy(() -> docker.compose("up", "-d")).isInstanceOf(IOException.class).hasMessageContaining("尚未确认");
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void pinsEngineAndSeparatesCommandEnvironmentAndSecrets() throws Exception {
        var docker = stub("""
                if [ "$1" = context ]; then echo "dev|unix:///tmp/local.sock"; exit; fi
                if [ "$3" = version ]; then exit; fi
                echo "$*"
                echo "$DOCKER_HOST|$COMPOSE_DISABLE_ENV_FILE|$DOCKER_CONTEXT|$COMPOSE_FILE|$OA_SECRET"
                /bin/cat >stdin
                """);
        docker.ensureLocalEngine();
        assertThat(docker.composeWithInput("test-secret", "exec", "-T", "mail", "curl", "-K", "-"))
                .isEqualTo("""
                        --host unix:///tmp/local.sock compose -p flowoa-mail -f compose.yaml exec -T mail curl -K -
                        unix:///tmp/local.sock|1|||
                        """);
        assertThat(Files.readString(directory.resolve("stdin"))).isEqualTo("test-secret");
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void rejectsRemoteContextAndNeverEchoesFailureOutput() throws Exception {
        var remote = stub("echo 'production|ssh://example.com'");
        assertThatThrownBy(remote::ensureLocalEngine).isInstanceOf(IOException.class).hasMessageContaining("本机 Docker 套接字");
        var docker = stub("""
                if [ "$1" = context ]; then echo 'dev|unix:///tmp/local.sock'; exit; fi
                if [ "$3" = version ]; then exit; fi
                echo 'one-time-secret'
                echo 'one-time-secret' >&2
                exit 1
                """);
        docker.ensureLocalEngine();
        assertThatThrownBy(() -> docker.compose("up", "-d")).isInstanceOf(IOException.class)
                .hasMessageContaining("启动邮件容器失败").hasNoCause().hasMessageNotContaining("one-time-secret");
    }

    private MailDocker stub(String script) throws IOException {
        Path executable = Files.writeString(directory.resolve("fake-docker"), "#!/bin/sh\n" + script);
        assertThat(executable.toFile().setExecutable(true, true)).isTrue();
        return new MailDocker(directory, executable.toString(), Map.of(
                "DOCKER_CONTEXT", "dev", "COMPOSE_FILE", "foreign.yml", "OA_SECRET", "other-secret"));
    }
}
