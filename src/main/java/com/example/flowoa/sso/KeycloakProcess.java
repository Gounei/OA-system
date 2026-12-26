package com.example.flowoa.sso;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipInputStream;

/** 由持有缓存目录独占锁的本地 OA 调用。只准备 Keycloak，不接管进程生命周期。 */
public final class KeycloakProcess {
    static final String VERSION = "26.8.4";
    private static final String SHA256 = "4e9aad1a4beed29335f2b4e0880cbf63409c9e87ec99ae2de89a44870e88b1d0";
    private static final URI SOURCE = URI.create("https://repo.maven.apache.org/maven2/org/keycloak/"
            + "keycloak-quarkus-dist/" + VERSION + "/keycloak-quarkus-dist-" + VERSION + ".zip");
    private static final Set<String> SYSTEM_ENV = Set.of("HOME", "LANG", "LC_ALL", "LC_CTYPE", "PATH", "TMPDIR",
            "SYSTEMROOT", "WINDIR", "TEMP", "TMP", "COMSPEC", "OS", "USERPROFILE", "PATHEXT");

    private KeycloakProcess() {}

    public static ProcessBuilder builder(Path cache, int oaPort, int idpPort, int portalPort,
                                         String oaSecret, String portalSecret) throws IOException, InterruptedException {
        return configure(install(cache.toAbsolutePath()), oaPort, idpPort, portalPort, oaSecret, portalSecret);
    }

    static ProcessBuilder configure(Path home, int oaPort, int idpPort, int portalPort,
                                    String oaSecret, String portalSecret) throws IOException {
        copy("/sso/flowoa-realm.json", home.resolve("data/import/flowoa-realm.json"));
        Path theme = home.resolve("themes/flowoa/login");
        for (var file : List.of("theme.properties", "messages/messages_zh_Hans.properties", "resources/css/flowoa.css")) {
            copy("/sso/theme/flowoa/login/" + file, theme.resolve(file));
        }
        copy("/static/favicon.svg", theme.resolve("resources/img/favicon.svg"));
        copy("/static/img/skyline.webp", theme.resolve("resources/img/skyline.webp"));

        // 使用发行包的启动器，保留首次配置构建后的自动重启。相对路径避免命令解释器处理含空格的目录名。
        boolean windows = File.separatorChar == '\\';
        var process = windows ? new ProcessBuilder("cmd.exe", "/d", "/c", "bin\\kc.bat")
                : new ProcessBuilder("/bin/sh", "bin/kc.sh");
        process.directory(home.toFile());
        process.command().addAll(List.of("start-dev", "--db=dev-mem", "--http-host=127.0.0.1", "--http-port=" + idpPort,
                "--hostname=http://127.0.0.1:" + idpPort, "--import-realm"));
        var env = process.environment();
        env.keySet().removeIf(key -> !SYSTEM_ENV.contains(key.toUpperCase(Locale.ROOT)));
        env.put("JAVA_HOME", System.getProperty("java.home"));
        if (!windows) env.put("JAVA_OPTS_APPEND", "-Djdk.net.hosts.file=/etc/hosts");
        env.put("SSO_OA_PORT", Integer.toString(oaPort));
        env.put("SSO_IDP_PORT", Integer.toString(idpPort));
        env.put("SSO_PORTAL_PORT", Integer.toString(portalPort));
        env.put("SSO_OA_SECRET", oaSecret);
        env.put("SSO_PORTAL_SECRET", portalSecret);
        env.put("KC_BOOTSTRAP_ADMIN_USERNAME", "bootstrap");
        byte[] password = new byte[32];
        new SecureRandom().nextBytes(password);
        env.put("KC_BOOTSTRAP_ADMIN_PASSWORD", HexFormat.of().formatHex(password));
        return process;
    }

    private static void copy(String resource, Path target) throws IOException {
        try (var in = KeycloakProcess.class.getResourceAsStream(resource)) {
            if (in == null) throw new IOException("缺少认证中心资源 " + resource);
            Files.createDirectories(target.getParent());
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static Path install(Path cache) throws IOException, InterruptedException {
        Path archive = cache.resolve("keycloak-" + VERSION + ".zip");
        if (Files.exists(archive)) verify(archive);
        else download(archive);

        Path home = cache.resolve("runtime-" + VERSION);
        if (Files.isDirectory(home)) return home;
        // 解压成功后才发布整个目录，意外中断时下一次仍可从校验过的 ZIP 恢复。
        Path staging = Files.createTempDirectory(cache, ".extract-");
        try {
            Path distribution = staging.resolve("keycloak-" + VERSION);
            try (var zip = new ZipInputStream(Files.newInputStream(archive))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    if (Thread.interrupted()) throw new InterruptedException();
                    Path target = staging.resolve(entry.getName()).normalize();
                    if (!target.startsWith(distribution)) throw new IOException("Keycloak 压缩包路径无效");
                    if (entry.isDirectory()) Files.createDirectories(target);
                    else {
                        Files.createDirectories(target.getParent());
                        Files.copy(zip, target);
                    }
                }
            }
            return Files.move(distribution, home);
        } finally {
            try (var files = Files.walk(staging)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }

    private static void download(Path archive) throws IOException, InterruptedException {
        Path part = Files.createTempFile(archive.getParent(), ".download-", ".part");
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()) {
            var request = HttpRequest.newBuilder(SOURCE).timeout(Duration.ofMinutes(4)).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofFile(part));
            if (response.statusCode() != 200) throw new IOException("Keycloak 下载失败，HTTP " + response.statusCode());
            verify(part);
            Files.move(part, archive);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private static void verify(Path archive) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var in = new DigestInputStream(Files.newInputStream(archive), digest)) {
                in.transferTo(OutputStream.nullOutputStream());
            }
            if (!SHA256.equals(HexFormat.of().formatHex(digest.digest()))) {
                throw new IOException("Keycloak 压缩包未通过 SHA-256 校验 " + archive);
            }
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
