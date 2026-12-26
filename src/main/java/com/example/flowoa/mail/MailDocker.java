package com.example.flowoa.mail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 只管理本机的 flowoa-mail 项目，选定引擎后不随 Docker 上下文切换。 */
final class MailDocker {
    private static final Set<String> SYSTEM_ENV = Set.of("HOME", "LANG", "PATH", "TMPDIR", "USER", "LOGNAME",
            "XDG_RUNTIME_DIR", "DOCKER_CONFIG", "SYSTEMROOT", "WINDIR", "TEMP", "TMP", "COMSPEC", "USERPROFILE",
            "PATHEXT", "APPDATA", "LOCALAPPDATA", "PROGRAMDATA");
    private static final String ENGINE_ERROR = "本机 Docker 引擎不可用，请启动 Docker 后重试";
    private final Path directory;
    private final String docker;
    private final Map<String, String> environment;
    private String endpoint;

    MailDocker(Path directory) {
        this(directory, "docker", System.getenv());
    }

    MailDocker(Path directory, String docker, Map<String, String> environment) {
        this.directory = directory;
        this.docker = docker;
        this.environment = environment;
    }

    void ensureLocalEngine() throws IOException, InterruptedException {
        endpoint = null;
        String context = environment.getOrDefault("DOCKER_CONTEXT", "");
        String host = environment.getOrDefault("DOCKER_HOST", "");
        if (!host.isBlank() && !context.isBlank()) {
            throw new IOException("请只设置 DOCKER_HOST 或 DOCKER_CONTEXT 其中一项");
        }
        if (host.isBlank()) {
            var inspect = command(docker, "context", "inspect", "--format", "{{.Name}}|{{.Endpoints.docker.Host}}");
            if (!context.isBlank()) inspect.environment().put("DOCKER_CONTEXT", context);
            String[] current = run(inspect, "", 10, "无法读取 Docker 上下文，请检查 Docker CLI").strip().split("[|]", 2);
            if (current.length != 2) throw new IOException("无法确定 Docker 端点");
            context = current[0];
            host = current[1];
        }
        if (!isLocal(host)) throw new IOException("演示邮箱仅允许本机 Docker 套接字，请切换到本机上下文");

        try {
            checkEngine(host);
        } catch (IOException unavailable) {
            if (!"orbstack".equals(context) || !System.getProperty("os.name").startsWith("Mac")) throw unavailable;
            run(command("orbctl", "start"), "", 60, "未能自动启动 OrbStack，请手动启动后重试");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (true) {
                try {
                    checkEngine(host);
                    break;
                } catch (IOException waiting) {
                    if (System.nanoTime() >= deadline) throw waiting;
                    Thread.sleep(500);
                }
            }
        }
        endpoint = host;
    }

    static boolean isLocal(String host) {
        return host.matches("unix:///[^/\\s?#][^\\r\\n?#]*") || host.matches("npipe:////[.]/pipe/[A-Za-z0-9_.-]+");
    }

    private void checkEngine(String host) throws IOException, InterruptedException {
        run(command(docker, "--host", host, "version", "--format", "{{.Server.Version}}"), "", 8, ENGINE_ERROR);
    }

    String compose(String... args) throws IOException, InterruptedException {
        return composeWithInput("", args);
    }

    String composeWithInput(String input, String... args) throws IOException, InterruptedException {
        if (endpoint == null) throw new IOException("尚未确认本机 Docker 引擎");
        var builder = command(docker, "--host", endpoint, "compose", "-p", "flowoa-mail", "-f", "compose.yaml");
        builder.environment().put("DOCKER_HOST", endpoint);
        builder.environment().put("COMPOSE_DISABLE_ENV_FILE", "1");
        builder.command().addAll(List.of(args));
        boolean downloads = Arrays.stream(args).anyMatch(arg -> arg.equals("up") || arg.equals("pull"));
        return run(builder, input, downloads ? 300 : 25, downloads
                ? "启动邮件容器失败，请检查 Docker Compose、镜像下载和端口占用"
                : "邮件容器操作失败，请检查 Docker Compose 和容器状态");
    }

    private ProcessBuilder command(String... args) {
        var builder = new ProcessBuilder(args).directory(directory.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
        var env = builder.environment();
        env.clear();
        environment.forEach((key, value) -> {
            if (SYSTEM_ENV.contains(key.toUpperCase(Locale.ROOT))) env.put(key, value);
        });
        return builder;
    }

    // 响应可能包含一次性管理员凭据，不透传命令、标准输出或错误内容。
    private static String run(ProcessBuilder builder, String input, int seconds, String failure)
            throws IOException, InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
        Process process;
        try {
            process = builder.start();
        } catch (IOException unavailable) {
            throw new IOException(failure);
        }
        try {
            var write = new FutureTask<Void>(() -> {
                try (var stdin = process.getOutputStream()) {
                    stdin.write(input.getBytes(StandardCharsets.UTF_8));
                }
                return null;
            });
            var read = new FutureTask<>(() -> {
                try (var stdout = process.getInputStream()) {
                    return stdout.readNBytes(1024 * 1024 + 1);
                }
            });
            Thread.startVirtualThread(read);
            Thread.startVirtualThread(write);
            if (!process.waitFor(seconds, TimeUnit.SECONDS)) throw new IOException(failure + "（超时）");
            if (process.exitValue() != 0) throw new IOException(failure);
            write.get(2, TimeUnit.SECONDS);
            byte[] output = read.get(2, TimeUnit.SECONDS);
            if (output.length > 1024 * 1024) throw new IOException("邮件容器输出过大");
            return new String(output, StandardCharsets.UTF_8);
        } catch (ExecutionException | TimeoutException failed) {
            throw new IOException(failure);
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
    }
}
