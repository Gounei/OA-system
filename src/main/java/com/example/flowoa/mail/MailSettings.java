package com.example.flowoa.mail;

import java.net.URI;

import org.springframework.core.env.Environment;

record MailSettings(String mode, URI endpoint, String domain) {
    static final String LOCAL_DOMAIN = "flowoa.test";
    static final URI LOCAL_ENDPOINT = URI.create("https://127.0.0.1:18443");
    static final MailSettings OFF = new MailSettings("off", null, "");

    static MailSettings from(Environment env) {
        if (!env.getProperty("oa.mail.enabled", Boolean.class, false) || env.matchesProfiles("test")) return OFF;
        String endpoint = env.getProperty("oa.mail.endpoint", "").strip();
        String domain = env.getProperty("oa.mail.domain", "").strip();
        if (env.getProperty("oa.mail.auto-start", Boolean.class, false)) {
            String db = env.getProperty("spring.datasource.url", "").split(";", 2)[0];
            if (!env.matchesProfiles("demo & !mysql & !prod") || !"127.0.0.1".equals(env.getProperty("server.address"))
                    || !(db.equals("jdbc:h2:file:./data/flowoa") || db.startsWith("jdbc:h2:mem:"))) return OFF;
            if (!endpoint.isEmpty() || !domain.isEmpty()) throw new IllegalArgumentException();
            return new MailSettings("local", LOCAL_ENDPOINT, LOCAL_DOMAIN);
        }
        URI uri = URI.create(endpoint);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getPort() == 0 || uri.getPort() > 65535 || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !("".equals(uri.getRawPath()) || "/".equals(uri.getRawPath()))
                || domain.length() > 253 || !domain.matches("(?i)([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}")) {
            throw new IllegalArgumentException();
        }
        return new MailSettings("external", uri, domain);
    }

    boolean local() { return mode.equals("local"); }
}
