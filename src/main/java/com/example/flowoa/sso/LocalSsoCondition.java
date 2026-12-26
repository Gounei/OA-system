package com.example.flowoa.sso;

import java.util.stream.IntStream;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** 预置认证中心仅可用于回环地址上的本地演示，不接入其他业务数据库。 */
public final class LocalSsoCondition implements Condition {
    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return enabled(context.getEnvironment());
    }

    static boolean enabled(Environment env) {
        if (!env.matchesProfiles("demo & !test & !mysql & !prod")
                || !"true".equalsIgnoreCase(env.getProperty("oa.sso.enabled"))
                || !"127.0.0.1".equals(env.getProperty("server.address"))
                || env.getProperty("server.ssl.enabled", Boolean.class, false)
                || !env.getProperty("server.servlet.context-path", "").isEmpty()) return false;

        String database = env.getProperty("spring.datasource.url", "").split(";", 2)[0];
        if (!database.equals("jdbc:h2:file:./data/flowoa") && !database.startsWith("jdbc:h2:mem:")) return false;
        try {
            int oa = Integer.parseInt(env.getRequiredProperty("server.port"));
            int idp = Integer.parseInt(env.getRequiredProperty("oa.sso.idp-port"));
            int portal = Integer.parseInt(env.getRequiredProperty("oa.sso.portal-port"));
            return oa != idp && oa != portal && idp != portal
                    && IntStream.of(oa, idp, portal).allMatch(port -> port >= 1024 && port <= 65535);
        } catch (IllegalArgumentException | IllegalStateException invalidPorts) {
            return false;
        }
    }
}
