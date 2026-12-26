package com.example.flowoa.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StalwartSetupTest {
    @TempDir Path directory;

    @Test
    void recoversInitialAdministratorAndPublicCertificateFromExistingVolumes() throws Exception {
        var docker = mock(MailDocker.class);
        String pending = response("Bootstrap/set", """
                {"updated":{"singleton":{"username":"admin@flowoa.test","secret":"one-time"}}}
                """);
        when(docker.compose(any(String[].class))).thenReturn("", pending, "");
        when(docker.composeWithInput(anyString(), any(String[].class))).thenReturn(
                response("Domain/get", """
                        {"list":[{"name":"flowoa.test","id":"b"}]}
                        """),
                response("MtaStageRcpt/get", """
                        {"list":[{"allowRelaying":{"else":"false","match":{}}}]}
                        """),
                response("MtaOutboundStrategy/get", """
                        {"list":[{"route":{"else":"'local'","match":{}}}]}
                        """),
                response("Certificate/get", """
                        {"list":[{"id":"cert","notValidAfter":"2099-01-01T00:00:00Z","certificate":{"value":"restored"}}]}
                        """),
                response("Account/get", """
                        {"list":[{"name":"zhangwei","domainId":"b"}]}
                        """));
        Files.writeString(directory.resolve("cert.pem"), "outdated");
        // 只有数据卷，没有用户密码备份时，应停下且不能覆盖原有账号。
        assertThatThrownBy(() -> new StalwartSetup(docker, directory).prepare())
                .isInstanceOf(IOException.class).hasMessageContaining("accounts.json");
        assertThat(directory.resolve("admin.txt")).hasContent("admin@flowoa.test:one-time");
        assertThat(directory.resolve("cert.pem")).hasContent("restored");
        assertThat(directory.resolve("accounts.json")).doesNotExist();
        verify(docker).compose("exec", "-T", "mail", "rm", "-f", "/etc/stalwart/.bootstrap-result");
    }

    @Test
    void neverReinitializesAnExistingStoreWhenAdminCredentialsAreMissing() throws Exception {
        var docker = mock(MailDocker.class);
        when(docker.compose(any(String[].class))).thenReturn("");
        assertThatThrownBy(() -> new StalwartSetup(docker, directory).prepare())
                .isInstanceOf(IOException.class).hasMessageContaining("admin.txt");
        verify(docker, never()).composeWithInput(anyString(), any(String[].class));
        assertThat(directory.resolve("admin.txt")).doesNotExist();
    }

    private String response(String method, String body) {
        return """
                {"methodResponses":[["x:%s",%s,"oa"]]}
                """.formatted(method, body);
    }
}
