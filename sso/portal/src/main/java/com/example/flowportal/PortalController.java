package com.example.flowportal;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.annotation.RegisteredOAuth2AuthorizedClient;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Controller
class PortalController {
    record Employee(String fullName, String username, String email, String department, String role) {}

    private final String oaUrl;
    private final RestClient oa;

    PortalController(@Value("${portal.oa-url}") String oaUrl, RestClient.Builder builder) {
        this.oaUrl = oaUrl;
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var transport = new JdkClientHttpRequestFactory(http);
        transport.setReadTimeout(Duration.ofSeconds(5));
        this.oa = builder.baseUrl(oaUrl).requestFactory(transport).build();
    }

    // 页面和下载分别向 OA 校验账号，不能复用上次访问时的在职状态或名片。
    private Employee employee(OAuth2AuthorizedClient client) {
        Employee employee = oa.get().uri("/api/sso/me")
                .headers(headers -> headers.setBearerAuth(client.getAccessToken().getTokenValue()))
                .accept(MediaType.APPLICATION_JSON).retrieve()
                .onStatus(status -> status.value() == 401 || status.value() == 403, (request, response) -> {
                    throw new AccessDeniedException("当前账号无法访问员工服务");
                })
                .onStatus(status -> !status.is2xxSuccessful(), (request, response) -> {
                    throw new RestClientException("员工服务暂时不可用");
                })
                .body(Employee.class);
        if (employee == null || employee.fullName() == null || employee.fullName().isBlank()) {
            throw new RestClientException("未能获取员工资料");
        }
        return employee;
    }

    @GetMapping("/")
    String home(@RegisteredOAuth2AuthorizedClient("keycloak") OAuth2AuthorizedClient client, Model model) {
        model.addAttribute("employee", employee(client));
        model.addAttribute("oaUrl", oaUrl + "/oauth2/authorization/keycloak");
        return "portal";
    }

    @GetMapping("/card.vcf")
    ResponseEntity<String> card(@RegisteredOAuth2AuthorizedClient("keycloak") OAuth2AuthorizedClient client) {
        Employee person = employee(client);
        String name = escape(person.fullName());
        String card = String.join("\r\n", "BEGIN:VCARD", "VERSION:3.0", "FN:" + name, "N:" + name + ";;;;",
                "NICKNAME:" + escape(person.username()), "EMAIL;TYPE=WORK:" + escape(person.email()),
                "ORG:" + escape(person.department()),
                "ROLE:" + escape(person.role()), "END:VCARD", "");
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=contact.vcf")
                .contentType(MediaType.parseMediaType("text/vcard;charset=UTF-8")).body(card);
    }

    private static String escape(String field) {
        if (field == null) return "";
        return field.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,")
                .replace("\r", "").replace("\n", "\\n");
    }

    @ExceptionHandler({RestClientException.class, OAuth2AuthorizationException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    String unavailable(@AuthenticationPrincipal OidcUser user, Model model) {
        model.addAttribute("unavailable", true);
        return denied(user, model);
    }

    @GetMapping("/access-denied")
    @ResponseStatus(HttpStatus.FORBIDDEN)
    String denied(@AuthenticationPrincipal OidcUser user, Model model) {
        model.addAttribute("signedIn", user != null);
        model.addAttribute("oaUrl", oaUrl + "/login");
        return "denied";
    }
}
