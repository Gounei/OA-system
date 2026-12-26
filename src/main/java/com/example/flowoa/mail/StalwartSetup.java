package com.example.flowoa.mail;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 仅通过容器内回环地址完成本地初始化。宿主机不开放引导端口，也不接收管理密码参数。 */
final class StalwartSetup {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CONTROL = "http://127.0.0.1:8080";
    private final MailDocker docker;
    private final Path directory;
    private String credentials;

    StalwartSetup(MailDocker docker, Path directory) {
        this.docker = docker;
        this.directory = directory;
    }

    void prepare() throws IOException, InterruptedException {
        waitForServer();
        Path admin = directory.resolve("admin.txt");
        if (Files.notExists(admin)) {
            bootstrap();
            restart();
        }
        docker.compose("exec", "-T", "mail", "rm", "-f", "/etc/stalwart/.bootstrap-result");
        credentials = Files.readString(admin).strip();
        String domain = domainId();
        boolean changed = restrictDelivery();
        changed |= provisionCertificate();
        provisionAccounts(domain);
        if (changed) restart();
    }

    private void waitForServer() throws IOException, InterruptedException {
        docker.compose("exec", "-T", "mail", "curl", "-fsS", "--retry", "16", "--retry-delay", "1",
                "--retry-all-errors", "--max-time", "2", CONTROL + "/healthz/ready");
    }

    private void restart() throws IOException, InterruptedException {
        docker.compose("restart", "-t", "8", "mail");
        waitForServer();
    }

    private void bootstrap() throws IOException, InterruptedException {
        // 首次初始化只返回一次管理员密码。若上次已落库但宿主机尚未保存，先恢复该响应。
        String pending = docker.compose("exec", "-T", "mail", "sh", "-ec",
                "if [ -s /etc/stalwart/config.json ] && [ -s /etc/stalwart/.bootstrap-result ]; then "
                        + "cat /etc/stalwart/.bootstrap-result; fi");
        if (!pending.isBlank()) {
            saveAdmin(result("x:Bootstrap/set", pending).path("updated").path("singleton"));
            return;
        }
        credentials = docker.compose("exec", "-T", "mail", "sh", "-c",
                "test ! -s /etc/stalwart/config.json && cat /dev/shm/bootstrap || true").strip();
        if (!credentials.startsWith("admin:")) throw new IOException("已有邮件配置，请恢复对应的 admin.txt，未重置邮箱");
        var settings = Map.of("defaultHostname", "mail.flowoa.test", "defaultDomain", MailSettings.LOCAL_DOMAIN,
                "requestTlsCertificate", false, "generateDkimKeys", false, "publishMx", false,
                "tracer", Map.of("@type", "Stdout", "enable", true, "level", "warn"));
        saveAdmin(update("Bootstrap", settings));
    }

    private void saveAdmin(JsonNode admin) throws IOException {
        save("admin.txt", required(admin, "username") + ":" + required(admin, "secret"));
    }

    private String domainId() throws IOException, InterruptedException {
        for (var domain : list("Domain", "name", "id")) {
            if (MailSettings.LOCAL_DOMAIN.equals(domain.path("name").asText())) return required(domain, "id");
        }
        throw new IOException("本机邮件域与演示配置不符，已停止初始化");
    }

    private boolean restrictDelivery() throws IOException, InterruptedException {
        boolean changed = false;
        for (String type : List.of("MtaStageRcpt", "MtaOutboundStrategy")) {
            boolean inbound = type.equals("MtaStageRcpt");
            String field = inbound ? "allowRelaying" : "route";
            String value = inbound ? "false" : "'local'";
            var current = call(type + "/get", Map.of("ids", List.of("singleton"))).path("list").path(0).path(field);
            if (!value.equals(current.path("else").asText()) || !current.path("match").isEmpty()) {
                update(type, Map.of(field, Map.of("match", Map.of(), "else", value)));
                changed = true;
            }
        }
        return changed;
    }

    private boolean provisionCertificate() throws IOException, InterruptedException {
        var certificates = list("Certificate", "id", "notValidAfter", "certificate");
        if (certificates.size() > 1) throw new IOException("本机邮件实例有多个证书，已停止自动配置");
        var cert = certificates.path(0);
        if (!certificates.isEmpty()
                && Instant.parse(required(cert, "notValidAfter")).isAfter(Instant.now().plus(30, ChronoUnit.DAYS))) {
            String publicPem = required(cert.path("certificate"), "value");
            Path local = directory.resolve("cert.pem");
            if (Files.notExists(local) || !Files.readString(local).equals(publicPem)) save("cert.pem", publicPem);
            return false;
        }
        var pair = MailCertificate.generate(directory);
        var fields = Map.of("certificate", Map.of("@type", "Text", "value", pair.certificatePem()),
                "privateKey", Map.of("@type", "Text", "secret", pair.privateKeyPem()));
        if (certificates.isEmpty()) {
            create("Certificate", Map.of("local", fields));
        } else {
            String id = required(cert, "id");
            if (!call("Certificate/set", Map.of("update", Map.of(id, fields))).path("updated").has(id)) {
                throw new IOException("更新本机邮件证书失败");
            }
        }
        save("cert.pem", pair.certificatePem());
        return true;
    }

    private void provisionAccounts(String domain) throws IOException, InterruptedException {
        var accounts = list("Account", "name", "domainId");
        var existing = new HashSet<String>();
        for (var user : accounts) {
            if (domain.equals(user.path("domainId").asText())) existing.add(required(user, "name"));
        }
        Path file = directory.resolve("accounts.json");
        JsonNode saved = Files.notExists(file) ? JSON.createObjectNode() : JSON.readTree(file.toFile());
        if (!(saved instanceof ObjectNode mappings)) throw new IOException("本地邮箱账号文件格式无效");
        var missing = new HashMap<String, Object>();
        var random = new SecureRandom();
        boolean changed = false;
        for (var user : MailAccounts.DEMO.entrySet()) {
            String username = user.getKey();
            String name = MailAccounts.localPart(username);
            String address = name + "@" + MailSettings.LOCAL_DOMAIN;
            if (!mappings.has(username)) {
                if (existing.contains(name)) {
                    throw new IOException("演示邮箱已存在，请恢复 accounts.json，未重置密码");
                }
                mappings.putObject(username).put("address", address)
                        .put("password", HexFormat.of().formatHex(random.generateSeed(24)));
                changed = true;
            }
            if (!address.equals(required(mappings.path(username), "address"))) {
                throw new IOException("本地邮箱绑定不匹配，请检查 accounts.json");
            }
            String password = required(mappings.path(username), "password");
            if (!existing.contains(name)) {
                missing.put(username, Map.of("@type", "User", "name", name, "description", user.getValue().name(),
                        "domainId", domain, "credentials", Map.of("0", Map.of("@type", "Password", "secret", password))));
            }
        }
        // 先原子保存新增凭据，再请求建号。网络中断后可复用相同的密码安全重试。
        if (changed) save("accounts.json", JSON.writerWithDefaultPrettyPrinter().writeValueAsString(mappings));
        if (!missing.isEmpty()) create("Account", missing);
    }

    private JsonNode list(String type, String... properties) throws IOException, InterruptedException {
        var list = call(type + "/get", Map.of("properties", properties)).path("list");
        if (!list.isArray()) throw new IOException("无法读取本地邮件配置 " + type);
        return list;
    }

    private void create(String type, Map<String, ?> entries) throws IOException, InterruptedException {
        var result = call(type + "/set", Map.of("create", entries)).path("created");
        if (!entries.keySet().stream().allMatch(result::has)) throw new IOException("创建本地邮件配置失败 " + type);
    }

    private JsonNode update(String type, Map<String, ?> fields) throws IOException, InterruptedException {
        var result = call(type + "/set", Map.of("update", Map.of("singleton", fields))).path("updated");
        if (!result.has("singleton")) throw new IOException("更新本地邮件配置失败 " + type);
        return result.get("singleton");
    }

    private JsonNode call(String method, Map<String, ?> arguments) throws IOException, InterruptedException {
        String name = "x:" + method;
        String payload = JSON.writeValueAsString(Map.of("using", List.of("urn:ietf:params:jmap:core", "urn:stalwart:jmap"),
                "methodCalls", List.of(List.of(name, arguments, "oa"))));
        // curl 从 stdin 读取配置，避免向命令行、环境变量和应用日志写入密码及证书私钥。
        String config = "header = \"Authorization: Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(UTF_8))
                + "\"\nheader = \"Content-Type: application/json\"\ndata-binary = " + JSON.writeValueAsString(payload) + "\n";
        String response;
        if ("Bootstrap/set".equals(method)) {
            response = docker.composeWithInput(config, "exec", "-T", "mail", "sh", "-ec",
                    "umask 077; curl -fsS --max-time 12 -K - -o /etc/stalwart/.bootstrap-result "
                            + CONTROL + "/jmap/; cat /etc/stalwart/.bootstrap-result");
        } else {
            response = docker.composeWithInput(config, "exec", "-T", "mail", "curl", "-fsS",
                    "--max-time", "12", "-K", "-", CONTROL + "/jmap/");
        }
        return result(name, response);
    }

    private static JsonNode result(String name, String response) throws IOException {
        var result = JSON.readTree(response).path("methodResponses").path(0);
        if (!name.equals(result.path(0).asText())) throw new IOException("邮件初始化请求失败 " + name);
        return result.path(1);
    }

    private static String required(JsonNode node, String key) throws IOException {
        String value = node.path(key).asText("");
        if (value.isBlank()) throw new IOException("本地邮件配置缺少字段 " + key);
        return value;
    }

    private void save(String name, String value) throws IOException {
        Path temp = Files.createTempFile(directory, ".setup-", ".tmp");
        try {
            if (temp.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------"));
            }
            Files.writeString(temp, value);
            Files.move(temp, directory.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
