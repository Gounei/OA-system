package com.example.flowoa.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DemoMailboxUpgradeTest {
    @Test
    void upgradesThreeExistingMailboxesWithoutChangingTheirPasswordsOrAdminRights(@TempDir Path directory)
            throws Exception {
        var json = new ObjectMapper();
        var docker = mock(MailDocker.class);
        Files.writeString(directory.resolve("admin.txt"), "admin@flowoa.test:separate");
        var file = directory.resolve("accounts.json");
        Files.writeString(file, """
                {"zhangwei":{"address":"zhangwei@flowoa.test","password":"retained-a"},
                 "wangfang":{"address":"wangfang@flowoa.test","password":"retained-b"},
                 "manager":{"address":"manager@flowoa.test","password":"retained-c"}}
                """);
        var previous = json.readTree(file.toFile());
        when(docker.composeWithInput(anyString(), any(String[].class))).thenAnswer(invocation -> {
            String input = invocation.getArgument(0);
            String data = input.substring(input.indexOf("data-binary = ") + "data-binary = ".length());
            var call = json.readTree(json.readValue(data, String.class)).path("methodCalls").path(0);
            String method = call.path(0).textValue();
            String body = switch (method) {
                case "x:Domain/get" -> """
                        {"list":[{"name":"flowoa.test","id":"b"}]}
                        """;
                case "x:MtaStageRcpt/get" -> """
                        {"list":[{"allowRelaying":{"else":"false","match":{}}}]}
                        """;
                case "x:MtaOutboundStrategy/get" -> """
                        {"list":[{"route":{"else":"'local'","match":{}}}]}
                        """;
                case "x:Certificate/get" -> """
                        {"list":[{"id":"cert","notValidAfter":"2099-01-01T00:00:00Z","certificate":{"value":"cert"}}]}
                        """;
                case "x:Account/get" -> """
                        {"list":[{"name":"admin","domainId":"b"},{"name":"zhangwei","domainId":"b"},
                          {"name":"wangfang","domainId":"b"},{"name":"manager","domainId":"b"}]}
                        """;
                case "x:Account/set" -> {
                    var changes = call.path(1);
                    assertThat(changes.size()).isEqualTo(1);
                    var create = changes.path("create");
                    assertThat(create.size()).isEqualTo(8);
                    assertThat(create.path("admin").path("name").textValue()).isEqualTo("oa-admin");
                    for (var entry : create.properties()) {
                        assertThat(previous.has(entry.getKey())).isFalse();
                        assertThat(entry.getValue().path("@type").textValue()).isEqualTo("User");
                        assertThat(entry.getValue().has("roles")).isFalse();
                    }
                    yield json.createObjectNode().set("created", create).toString();
                }
                default -> throw new AssertionError(method);
            };
            return """
                    {"methodResponses":[["%s",%s,"oa"]]}
                    """.formatted(method, body);
        });
        new StalwartSetup(docker, directory).prepare();
        var upgraded = json.readTree(file.toFile());
        assertThat(upgraded.size()).isEqualTo(11);
        previous.properties().forEach(entry -> assertThat(upgraded.path(entry.getKey())).isEqualTo(entry.getValue()));
        assertThat(upgraded.path("admin").path("address").textValue()).isEqualTo("oa-admin@flowoa.test");
    }
}
