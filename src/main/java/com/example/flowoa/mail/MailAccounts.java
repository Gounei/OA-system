package com.example.flowoa.mail;

import static java.util.Map.entry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.text.Collator;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.mail.MailModels.Contact;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/** 由服务端为登录人映射邮箱。员工资料中可编辑的联系邮箱不参与授权。 */
@Service
final class MailAccounts {
    // ID 与 DataInitializer.seedEmployees 的插入顺序一致。用户名重新分配后不能继承原邮箱。
    record Demo(long id, String name) {}
    static final Map<String, Demo> DEMO = Map.ofEntries(
            entry("admin", new Demo(1, "陈明远")), entry("admin2", new Demo(2, "顾清和")),
            entry("hr", new Demo(3, "林晓雯")), entry("hr2", new Demo(4, "苏婉清")),
            entry("manager", new Demo(5, "周启航")), entry("manager2", new Demo(6, "赵文博")),
            entry("finance", new Demo(7, "沈静怡")), entry("finance2", new Demo(8, "方致远")),
            entry("zhangwei", new Demo(9, "张伟")), entry("lina", new Demo(10, "李娜")),
            entry("wangfang", new Demo(11, "王芳")));

    static String localPart(String username) {
        // Stalwart 将 admin 留给引导管理员，OA 管理员使用独立的普通邮箱。
        return "admin".equals(username) ? "oa-admin" : username;
    }

    record Credentials(String address, @JsonIgnore String password, String name) {
        @Override public String toString() { return "Credentials[redacted]"; }
    }

    private record Binding(long employeeId, String address, @JsonIgnore String password) {
        @Override public String toString() { return "Binding[redacted]"; }
    }

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Pattern LOCAL_PART = Pattern.compile("[a-z0-9_+-]+(?:[.][a-z0-9_+-]+)*");
    private static final Set<PosixFilePermission> OWNER_ONLY = Set.of(
            PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);

    private final EmployeeRepository employees;
    private final MailService mail;
    private final Environment environment;

    MailAccounts(EmployeeRepository employees, MailService mail, Environment environment) {
        this.employees = employees;
        this.mail = mail;
        this.environment = environment;
    }

    Credentials current(OaUserDetails user) {
        Employee employee = employees.findById(user.getId())
                .filter(user::matchesSession)
                .filter(e -> user.getUsername().equals(e.getUsername()) && !e.isPasswordChangeRequired())
                .orElseThrow(() -> new MailException(403, "账号状态已变化，请重新登录"));
        Binding binding = bindings().get(user.getUsername());
        if (binding == null || binding.employeeId() != employee.getId()) {
            throw new MailException(403, "当前账号尚未开通邮箱");
        }
        return new Credentials(binding.address(), binding.password(), employee.getFullName());
    }

    List<Contact> contacts() {
        var bindings = bindings();
        var order = Collator.getInstance(Locale.CHINA);
        return employees.directory().stream().filter(Employee::isEnabled)
                .filter(e -> {
                    var binding = bindings.get(e.getUsername());
                    return binding != null && binding.employeeId() == e.getId();
                })
                .map(e -> new Contact(e.getId(), e.getFullName(), bindings.get(e.getUsername()).address(),
                        e.getDepartment().getName(), e.getPosition()))
                .sorted(Comparator.comparing(Contact::department, order).thenComparing(Contact::name, order)
                        .thenComparingLong(Contact::id))
                .toList();
    }

    private Map<String, Binding> bindings() {
        var status = mail.status();
        if (!"ready".equals(status.state())) {
            throw new MailException(503, switch (status.state()) {
                case "starting" -> "邮箱正在启动，请稍后重试";
                case "off" -> "邮件服务尚未启用";
                default -> "邮件服务暂时不可用，请稍后重试";
            });
        }
        boolean local = "local".equals(status.mode());
        String external = environment.getProperty("oa.mail.accounts-file", environment.getProperty("OA_MAIL_ACCOUNTS_FILE", ""));
        if (!local && (!"external".equals(status.mode()) || external.isBlank())) {
            throw new MailException(503, "尚未配置企业邮箱账号");
        }
        try {
            Path path = local ? Path.of(environment.getRequiredProperty("user.home"), ".flowoa", "mail", "local", "accounts.json")
                    : Path.of(external);
            if (!path.isAbsolute() || !Files.isRegularFile(path)
                    || (path.getFileSystem().supportedFileAttributeViews().contains("posix")
                    && !OWNER_ONLY.containsAll(Files.getPosixFilePermissions(path)))) {
                throw invalidMapping();
            }
            return parse(JSON.readTree(path.toFile()), status.domain().toLowerCase(Locale.ROOT), local);
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            // 解析器的异常可能附带文件名、正文、凭据或其他敏感数据。
            throw invalidMapping();
        }
    }

    private static Map<String, Binding> parse(JsonNode root, String domain, boolean local) {
        if (!root.isObject()) throw invalidMapping();
        var entries = new HashMap<String, Binding>();
        var addresses = new HashSet<String>();
        var ids = new HashSet<Long>();
        for (var field : root.properties()) {
            String username = field.getKey();
            var account = field.getValue();
            var demo = DEMO.get(username);
            var id = account.path("employeeId");
            if (local ? demo == null : !id.isIntegralNumber() || !id.canConvertToLong()) throw invalidMapping();
            long employeeId = local ? demo.id() : id.longValue();
            String address = account.path("address").asText("").toLowerCase(Locale.ROOT);
            String password = account.path("password").textValue();
            int at = address.indexOf('@');
            if (username.isBlank() || employeeId < 1 || !ids.add(employeeId) || !addresses.add(address)
                    || at < 1 || at > 64 || !LOCAL_PART.matcher(address.substring(0, at)).matches()
                    || !address.substring(at + 1).equals(domain) || address.startsWith("admin@")
                    || (local && !address.equals(localPart(username) + "@" + MailSettings.LOCAL_DOMAIN))
                    || password == null || password.isBlank()) throw invalidMapping();
            entries.put(username, new Binding(employeeId, address, password));
        }
        return entries;
    }

    private static MailException invalidMapping() {
        return new MailException(503, "企业邮箱账号配置无效，请联系管理员");
    }
}
