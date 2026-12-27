package com.example.flowoa.mail;

import static com.example.flowoa.mail.MailModels.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 每个请求绑定当前员工。所有路径均由已配置的服务根地址构造，不跟随重定向。 */
final class JmapClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> CAPABILITIES = List.of("urn:ietf:params:jmap:core",
            "urn:ietf:params:jmap:mail", "urn:ietf:params:jmap:submission");
    private final HttpClient http;
    private final URI origin;
    private final Address sender;
    private final String auth;
    private final String accountId;

    JmapClient(HttpClient http, URI origin, MailAccounts.Credentials credentials) {
        this.http = http;
        this.origin = origin;
        sender = new Address(credentials.name(), credentials.address());
        auth = "Basic " + Base64.getEncoder().encodeToString(
                (credentials.address() + ":" + credentials.password()).getBytes(UTF_8));
        var session = json(request("/jmap/session").GET().build());
        if (!sender.email().equalsIgnoreCase(session.path("username").asText())) {
            throw new MailException(403, "当前员工与邮箱不匹配，请联系管理员");
        }
        accountId = validId(session.path("primaryAccounts").path("urn:ietf:params:jmap:mail").asText());
    }

    String accountId() { return accountId; }
    Address sender() { return sender; }

    JsonNode call(String method, Map<String, ?> arguments) {
        var params = new LinkedHashMap<String, Object>(arguments);
        params.put("accountId", accountId);
        var payload = Map.of("using", CAPABILITIES, "methodCalls", List.of(List.of(method, params, "oa")));
        var request = request("/jmap/").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.valueToTree(payload).toString())).build();
        var result = json(request).path("methodResponses").path(0);
        if (!method.equals(result.path(0).asText())) {
            if ("stateMismatch".equals(result.path(1).path("type").asText())) {
                throw new MailException(409, "邮箱内容已变更，请刷新后重试");
            }
            throw new MailException("邮件操作失败，请检查邮箱后重试");
        }
        return result.path(1);
    }

    Attachment upload(String name, String type, byte[] content) {
        var response = json(request("/jmap/upload/" + accountId + "/").header("Content-Type", type)
                .POST(HttpRequest.BodyPublishers.ofByteArray(content)).build());
        if (response.path("size").asLong(-1) != content.length) throw new MailException("附件上传未完成");
        return new Attachment(validId(response.path("blobId").asText()), name, type, content.length);
    }

    byte[] download(Attachment attachment) {
        var request = request("/jmap/download/" + accountId + "/" + validId(attachment.blobId())
                + "/attachment?accept=application/octet-stream").GET().build();
        return execute(request, 25 * 1024 * 1024);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(origin.resolve(path)).timeout(Duration.ofSeconds(18))
                .header("Authorization", auth);
    }

    private JsonNode json(HttpRequest request) {
        try {
            return JSON.readTree(execute(request, 8 * 1024 * 1024));
        } catch (IOException malformed) {
            throw new MailException("暂时无法读取邮箱内容，请稍后重试");
        }
    }

    private byte[] execute(HttpRequest request, int limit) {
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var input = response.body()) {
                int status = response.statusCode();
                if (status == 401 || status == 403) throw new MailException(403, "邮箱授权失败，请联系管理员");
                if (status == 429) throw new MailException(429, "操作过于频繁，请稍后再试");
                if (status < 200 || status >= 300) throw new MailException("邮件服务暂不可用，请稍后重试");
                byte[] bytes = input.readNBytes(limit + 1);
                if (bytes.length > limit) throw new MailException(413, "邮件内容过大，请使用邮件客户端查看");
                return bytes;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new MailException(503, "邮件操作已中断");
        } catch (IOException unavailable) {
            throw new MailException(503, "邮件服务连接中断，请稍后重试");
        }
    }

    private static String validId(String id) {
        if (!id.matches("[a-zA-Z0-9_-]{1,512}")) throw new MailException("暂时无法访问邮箱，请稍后重试");
        return id;
    }
}
