package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.TimeUnit;
import java.nio.file.Path;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.annotation.DirtiesContext;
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
    // 每个浏览器场景独占新建的内存库，避免停用账号、审批流调整或历史消息干扰其他场景。
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"approval", "approval-navigation", "personnel", "communications",
            "workspace-regression", "navigation", "chat-navigation", "form-controls", "application-validation",
            "organization-chart", "task-flow", "acceptance"})
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void browserWorkflow(String script, @LocalServerPort int port) throws Exception {
        var output = Path.of("target", "browser-" + script + ".log");
        ProcessBuilder command = new ProcessBuilder("node", "src/test/browser/" + script + ".cjs")
                .redirectErrorStream(true)
                .redirectOutput(output.toFile());
        command.environment().put("OA_E2E_URL", "http://127.0.0.1:" + port);
        Process browser = command.start();
        try {
            assertThat(browser.waitFor(165, TimeUnit.SECONDS)).as("浏览器回归超时").isTrue();
            assertThat(browser.exitValue()).as("浏览器输出见 %s", output).isZero();
        } finally {
            if (browser.isAlive()) browser.destroyForcibly().waitFor();
        }
    }
}
