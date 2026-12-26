package com.example.flowoa.sso;

import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.boot.system.ApplicationHome;

import com.example.flowoa.FlowOaApplication;

/** 从同一份构建产物启动独立门户，兼容可执行 JAR 与 IDE、Maven 的类路径。 */
public final class PortalProcess {
    private static final Set<String> SYSTEM_ENV = Set.of("HOME", "USERPROFILE", "SystemRoot", "WINDIR",
            "TMPDIR", "TMP", "TEMP", "LANG", "LC_ALL", "LC_CTYPE");

    private PortalProcess() {}

    public static ProcessBuilder builder(int oaPort, int idpPort, int portalPort, String portalSecret) {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var process = new ProcessBuilder(java);
        File source = new ApplicationHome(FlowOaApplication.class).getSource();
        if (source != null && source.isFile()) {
            process.command().addAll(List.of("-jar", source.getAbsolutePath()));
        } else {
            String classes = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator, -1))
                    .map(path -> Path.of(path).toAbsolutePath().toString())
                    .collect(Collectors.joining(File.pathSeparator));
            process.command().addAll(List.of("-cp", classes, FlowOaApplication.class.getName()));
        }
        process.command().add("--flowoa-portal");

        // 不继承 OA 的数据库凭据、Spring 配置与 JVM 参数。客户端密钥只放入子进程环境。
        var environment = process.environment();
        environment.keySet().retainAll(SYSTEM_ENV);
        environment.put("SSO_OA_PORT", Integer.toString(oaPort));
        environment.put("SSO_IDP_PORT", Integer.toString(idpPort));
        environment.put("SSO_PORTAL_PORT", Integer.toString(portalPort));
        environment.put("SSO_PORTAL_SECRET", portalSecret);
        return process;
    }
}
