package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.TimeUnit;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "spring.datasource.url=jdbc:h2:mem:browser_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
})
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "oa.browser.test", matches = "true")
class BrowserTests {
    @Test
    void approvalAcrossSessions(@LocalServerPort int port) throws Exception {
        ProcessBuilder command = new ProcessBuilder("node", "src/test/browser/approval.cjs")
                .redirectErrorStream(true)
                .redirectOutput(Path.of("target", "browser-test.log").toFile());
        command.environment().put("OA_E2E_URL", "http://127.0.0.1:" + port);
        Process browser = command.start();
        try {
            assertThat(browser.waitFor(100, TimeUnit.SECONDS)).as("浏览器回归超时").isTrue();
            assertThat(browser.exitValue()).as("浏览器输出见 target/browser-test.log").isZero();
        } finally {
            if (browser.isAlive()) browser.destroyForcibly().waitFor();
        }
    }
}
