package com.example.flowoa.sso;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

/** 只管理本次启动创建的两个子进程，认证服务的准备与退出不影响 OA 本地登录。 */
public final class LocalSsoServices {
    private static final Logger log = LoggerFactory.getLogger(LocalSsoServices.class);
    private final int oaPort;
    private final int idpPort;
    private final int portalPort;
    private final String oaSecret = secret();
    private final Path cache;
    private volatile String state = "starting";
    private Thread worker;

    LocalSsoServices(int oaPort, int idpPort, int portalPort, Path cache) {
        this.oaPort = oaPort;
        this.idpPort = idpPort;
        this.portalPort = portalPort;
        this.cache = cache;
    }

    public String state() { return state; }
    public boolean ready() { return "ready".equals(state); }
    public String oaUrl() { return "http://127.0.0.1:" + oaPort; }
    public String portalUrl() { return "http://localhost:" + portalPort + "/"; }
    public String issuer() { return "http://127.0.0.1:" + idpPort + "/realms/flowoa"; }
    String clientSecret() { return oaSecret; }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (worker != null) return;
        worker = Thread.ofPlatform().daemon().name("flowoa-local-sso").start(this::supervise);
    }

    @PreDestroy
    public synchronized void stop() throws InterruptedException {
        state = "off";
        if (worker == null) return;
        worker.interrupt();
        worker.join(10000);
    }

    private void supervise() {
        try {
            Files.createDirectories(cache);
            try (var channel = FileChannel.open(cache.resolve("service.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var lock = channel.tryLock()) {
                if (lock == null) throw new IOException("另一实例正在使用本地认证中心");
                checkPort(idpPort);
                checkPort(portalPort);
                launch();
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (Exception failure) {
            log.warn("本地统一认证未启用，密码登录仍可用。{}，日志目录 {}", failure.getMessage(), cache);
        } finally {
            state = "off";
        }
    }

    private void launch() throws Exception {
        String portalSecret = secret();
        log.info("后台准备本地统一认证，首次启动需下载 Keycloak。日志目录 {}", cache);
        var keycloak = KeycloakProcess.builder(cache, oaPort, idpPort, portalPort, oaSecret, portalSecret);
        try (var idp = launch(keycloak, "keycloak")) {
            awaitReady(idp, issuer() + "/.well-known/openid-configuration");
            try (var portal = launch(PortalProcess.builder(oaPort, idpPort, portalPort, portalSecret), "portal")) {
                awaitReady(portal, "http://127.0.0.1:" + portalPort + "/portal.css");
                state = "ready";
                log.info("统一身份认证已就绪，登录地址 {}/login，员工服务门户 {}", oaUrl(), portalUrl());
                try {
                    CompletableFuture.anyOf(idp.process.onExit(), portal.process.onExit()).get();
                    log.warn("本地认证服务退出，已关闭统一登录入口");
                } finally {
                    state = "off";
                }
            }
        }
    }

    private Child launch(ProcessBuilder builder, String name) throws IOException, InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
        return new Child(name, builder.redirectErrorStream(true).redirectOutput(cache.resolve(name + ".log").toFile()).start());
    }

    private static void checkPort(int port) throws IOException {
        try (var server = new ServerSocket()) {
            server.bind(new InetSocketAddress("127.0.0.1", port));
        } catch (IOException unavailable) {
            throw new IOException("本机端口 " + port + " 不可用", unavailable);
        }
    }

    private static void awaitReady(Child child, String address) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(2)).build();
        try (var http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(Duration.ofSeconds(1)).build()) {
            long end = System.nanoTime() + Duration.ofMinutes(2).toNanos();
            while (System.nanoTime() < end) {
                if (!child.process.isAlive()) throw new IOException(child.name + " 启动失败");
                try {
                    if (http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200) return;
                } catch (IOException waitingForPort) {
                    // 子进程监听端口前会短暂拒绝连接。
                }
                Thread.sleep(400);
            }
            throw new IOException(child.name + " 启动超时");
        }
    }

    private static String secret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private record Child(String name, Process process) implements AutoCloseable {
        @Override public void close() {
            // 发行包的命令行启动器可能在 JVM 外保留一层 shell。
            var children = process.descendants().toList();
            children.forEach(ProcessHandle::destroy);
            process.destroy();
            try {
                process.waitFor(3, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                for (var child : children) if (child.isAlive()) child.destroyForcibly();
                if (process.isAlive()) process.destroyForcibly();
            }
        }
    }
}
