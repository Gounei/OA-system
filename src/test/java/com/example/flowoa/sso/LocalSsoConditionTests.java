package com.example.flowoa.sso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

class LocalSsoConditionTests {
    private MockEnvironment demo() {
        var env = new MockEnvironment().withProperty("server.address", "127.0.0.1")
                .withProperty("server.port", "8090").withProperty("oa.sso.enabled", "true")
                .withProperty("oa.sso.idp-port", "18080").withProperty("oa.sso.portal-port", "18092")
                .withProperty("spring.datasource.url", "jdbc:h2:file:./data/flowoa;MODE=MySQL");
        env.setDefaultProfiles("demo");
        return env;
    }

    @Test
    void acceptsOnlyLocalDemoAndIsolatedMemory() {
        assertThat(LocalSsoCondition.enabled(demo())).isTrue();
        assertThat(LocalSsoCondition.enabled(demo().withProperty("spring.datasource.url", "jdbc:h2:mem:sso"))).isTrue();
        for (String url : new String[]{"jdbc:h2:file:./data/other", "jdbc:h2:tcp://localhost/demo", "jdbc:mysql://localhost/db"}) {
            assertThat(LocalSsoCondition.enabled(demo().withProperty("spring.datasource.url", url))).isFalse();
        }
        for (String profile : new String[]{"prod", "mysql", "test"}) {
            var env = demo();
            env.setActiveProfiles("demo", profile);
            assertThat(LocalSsoCondition.enabled(env)).isFalse();
        }
    }

    @Test
    void externalBindOptOutAndInvalidPortsDisableOnlySso() {
        assertThat(LocalSsoCondition.enabled(demo().withProperty("server.address", "0.0.0.0"))).isFalse();
        assertThat(LocalSsoCondition.enabled(demo().withProperty("oa.sso.enabled", "false"))).isFalse();
        for (String port : new String[]{"bad-port", "0", "8090", "18092", "65536"}) {
            assertThat(LocalSsoCondition.enabled(demo().withProperty("oa.sso.idp-port", port))).isFalse();
        }
    }

    @Test
    void refusesToAdoptOrStopAnExistingListener(@TempDir Path cache) throws Exception {
        try (var foreign = new ServerSocket()) {
            foreign.bind(new InetSocketAddress("127.0.0.1", 0));
            var services = new LocalSsoServices(8090, foreign.getLocalPort(), 18092, cache);
            services.start();
            try {
                await().atMost(Duration.ofSeconds(4)).until(() -> "off".equals(services.state()));
            } finally {
                services.stop();
            }
            assertThat(foreign.isClosed()).isFalse();
            assertThat(cache.resolve("keycloak.log")).doesNotExist();
        }
    }
}
