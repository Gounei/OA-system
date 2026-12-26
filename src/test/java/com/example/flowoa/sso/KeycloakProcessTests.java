package com.example.flowoa.sso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KeycloakProcessTests {
    @Test
    void invalidArchiveIsRejectedBeforeExtraction(@TempDir Path cache) throws IOException {
        Path archive = Files.writeString(cache.resolve("keycloak-" + KeycloakProcess.VERSION + ".zip"), "broken");
        assertThatThrownBy(() -> KeycloakProcess.builder(cache, 8090, 18080, 18092, "oa", "portal"))
                .isInstanceOf(IOException.class).hasMessageContaining("SHA-256");
        try (var files = Files.list(cache)) {
            assertThat(files).containsExactly(archive);
        }
    }

    @Test
    void usesLoopbackAndImportsRealmWithoutWritingSecrets(@TempDir Path home) throws IOException {
        var process = KeycloakProcess.configure(home, 8190, 18180, 18192, "test-oa-secret", "test-portal-secret");
        assertThat(process.command()).contains("--db=dev-mem", "--http-host=127.0.0.1", "--http-port=18180",
                "--hostname=http://127.0.0.1:18180", "--import-realm");
        assertThat(String.join(" ", process.command())).doesNotContain("test-oa-secret", "test-portal-secret");
        assertThat(process.environment()).containsEntry("JAVA_HOME", System.getProperty("java.home"))
                .containsEntry("SSO_OA_PORT", "8190").containsEntry("SSO_PORTAL_PORT", "18192")
                .containsEntry("SSO_OA_SECRET", "test-oa-secret").containsEntry("SSO_PORTAL_SECRET", "test-portal-secret");
        assertThat(Files.readString(home.resolve("data/import/flowoa-realm.json")))
                .contains("${SSO_OA_SECRET}", "${SSO_PORTAL_SECRET}").doesNotContain("test-oa-secret", "test-portal-secret");
        assertThat(home.resolve("themes/flowoa/login/resources/img/skyline.webp")).isRegularFile();
        assertThat(home.resolve("themes/flowoa/login/resources/img/favicon.svg")).isRegularFile();
    }
}
