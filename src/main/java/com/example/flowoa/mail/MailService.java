package com.example.flowoa.mail;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.convert.ConversionException;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

@Service
public final class MailService {
    private static final Logger log = LoggerFactory.getLogger(MailService.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Environment environment;
    private volatile Status status = new Status("off", "off", "");
    private record Connection(HttpClient http, URI origin) {}
    private volatile Connection connection;
    private Thread worker;

    public record Status(String state, String mode, String domain) {}

    MailService(Environment environment) {
        this.environment = environment;
    }

    public Status status() { return status; }

    JmapClient connect(MailAccounts.Credentials credentials) {
        Connection current = connection;
        if (current == null || !"ready".equals(status.state())) throw new MailException(503, "暂时无法连接邮箱，请稍后重试");
        return new JmapClient(current.http(), current.origin(), credentials);
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (worker != null) return;
        MailSettings settings;
        try {
            settings = MailSettings.from(environment);
        } catch (IllegalArgumentException | ConversionException invalid) {
            status = new Status("unavailable", "invalid", "");
            log.warn("邮件配置无效，请检查自动启动开关、HTTPS 服务地址与邮箱域名");
            return;
        }
        if (settings == MailSettings.OFF) return;
        status = new Status("starting", settings.mode(), settings.domain());
        worker = Thread.ofPlatform().daemon().name("flowoa-mail").start(() -> supervise(settings));
    }

    @PreDestroy
    public synchronized void stop() throws InterruptedException {
        if (worker != null) {
            worker.interrupt();
            worker.join(28000);
        }
        status = new Status("off", "off", "");
    }

    private void supervise(MailSettings settings) {
        try {
            if (settings.local()) {
                Path directory = Path.of(System.getProperty("user.home"), ".flowoa", "mail", "local").toAbsolutePath();
                log.info("后台准备本地邮件服务，首次运行需下载 Docker 镜像");
                try (var server = new LocalMailServer(directory, new MailDocker(directory))) {
                    server.start();
                    monitor(settings, MailCertificate.trust(directory.resolve("cert.pem")));
                }
            } else {
                monitor(settings, SSLContext.getDefault());
            }
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
        } catch (Exception failure) {
            status = new Status("unavailable", settings.mode(), settings.domain());
            // 杜绝将管理 API 响应或凭据文件中的内容带入日志。
            String reason = failure instanceof JsonProcessingException ? "初始化数据格式异常"
                    : failure.getClass() == IOException.class ? failure.getMessage() : failure.getClass().getSimpleName();
            log.warn("邮件服务未就绪，OA 其他功能仍可用。{}，排查步骤见 docs/MAIL.md", reason);
        }
    }

    private void monitor(MailSettings settings, SSLContext tls) throws InterruptedException {
        var request = HttpRequest.newBuilder(settings.endpoint().resolve("/jmap/session"))
                .timeout(Duration.ofSeconds(4)).build();
        try (var client = HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(2))
                .proxy(HttpClient.Builder.NO_PROXY).build()) {
            connection = new Connection(client, settings.endpoint());
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!Thread.currentThread().isInterrupted()) {
                boolean available = false;
                try {
                    var session = client.send(request, HttpResponse.BodyHandlers.ofString());
                    if (session.statusCode() == 200 && supportsMail(session.body(), settings.endpoint())) {
                        if (settings.local()) {
                            checkTls(tls, 10465);
                            checkTls(tls, 10993);
                        }
                        available = true;
                    }
                } catch (IOException unavailable) {
                    // 短暂断连或网关尚未完成启动。只改变可用性状态，不操作远端服务。
                }
                if (!available && status.state().equals("starting") && System.nanoTime() < deadline) {
                    Thread.sleep(600);
                    continue;
                }
                String state = available ? "ready" : "unavailable";
                if (!status.state().equals(state)) {
                    status = new Status(state, settings.mode(), settings.domain());
                    if (available) log.info("邮件服务已就绪，模式 {}，邮箱域 {}", settings.mode(), settings.domain());
                    else log.warn("邮件服务暂不可用，将自动复查连接，OA 其他功能仍可用");
                }
                Thread.sleep(30000);
            }
        } finally {
            connection = null;
        }
    }

    static boolean supportsMail(String body, URI origin) throws JsonProcessingException {
        var session = JSON.readTree(body);
        return session.path("capabilities").has("urn:ietf:params:jmap:mail")
                && origin.resolve("/jmap/").toString().equals(session.path("apiUrl").asText());
    }

    private static void checkTls(SSLContext tls, int port) throws IOException {
        try (var socket = (SSLSocket) tls.getSocketFactory().createSocket()) {
            var params = socket.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            socket.setSSLParameters(params);
            socket.setSoTimeout(2500);
            socket.connect(new InetSocketAddress("127.0.0.1", port), 2000);
            socket.startHandshake();
        }
    }
}
