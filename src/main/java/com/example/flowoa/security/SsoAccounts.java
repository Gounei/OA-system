package com.example.flowoa.security;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("oa.sso")
public record SsoAccounts(String portalUrl, Map<String, String> accounts) {
}
