package com.example.flowoa.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.web.util.UriComponentsBuilder;

import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.ApplicationDetailView;
import com.example.flowoa.security.OaUserDetails;

/** 来源只决定导航。每个入口有固定路径和自己的参数白名单，不接受任意返回地址。 */
public record ApplicationOrigin(String section, String label, String href, Map<String, String> params) {

    private static Map<String, String> context(Map<String, String> input) {
        String source = input.getOrDefault("source", "");
        List<String> fields = switch (source) {
            case "todos" -> List.of("source", "kind", "q", "focus", "sort", "todoPage");
            case "history" -> List.of("source", "page");
            case "ledger" -> List.of("source", "seal", "page");
            case "payments" -> List.of("source", "paid", "keyword", "page");
            case "approvals" -> List.of("source", "keyword", "page");
            case "dashboard" -> List.of("source", "queueKind");
            default -> List.of("scope", "type", "status", "keyword", "from", "to", "page");
        };
        Map<String, String> result = new LinkedHashMap<>();
        for (String field : fields) {
            String value = input.get(field);
            if (value != null && !value.isEmpty()) result.put(field, value);
        }
        return result;
    }

    private static String url(String path, Map<String, String> params) {
        var url = UriComponentsBuilder.fromPath(path);
        params.keySet().forEach(key -> url.queryParam(key, "{" + key + "}"));
        return url.encode().buildAndExpand(params).toUriString();
    }

    static String redirect(Long id, Map<String, String> input) {
        return "redirect:" + url("/applications/" + id, context(input));
    }

    static ApplicationOrigin workspace(Map<String, String> input) {
        var params = context(input);
        if ("dashboard".equals(params.get("source"))) {
            String kind = params.getOrDefault("queueKind", "all");
            String href = kind.matches("[a-z]{1,12}") && !"all".equals(kind)
                    ? "/dashboard?queueKind=" + kind : "/dashboard";
            return new ApplicationOrigin("dashboard", "工作台", href, params);
        }
        if (!"todos".equals(params.get("source"))) return null;
        int page;
        try {
            page = Integer.parseInt(params.getOrDefault("todoPage", "0"));
        } catch (NumberFormatException invalidPage) {
            page = 0;
        }
        var view = new TodoController.View(params.get("kind"), params.get("q"), params.get("focus"),
                params.get("sort"), page);
        return new ApplicationOrigin("todos", "待办中心", view.url(view.kind(), view.page(), view.focus()), params);
    }

    static ApplicationOrigin resolve(Map<String, String> input, ApplicationController.ListFilter filter,
                                     OaUserDetails user, ApplicationDetailView view) {
        var workspace = workspace(input);
        if (workspace != null) return workspace;
        var params = context(input);
        String source = params.getOrDefault("source", "");
        var query = new LinkedHashMap<String, String>();
        if (filter.page() > 0) query.put("page", filter.page().toString());
        if ("history".equals(source)) {
            return new ApplicationOrigin(source, "审批记录", url("/approvals/history", query), params);
        }
        if ("ledger".equals(source)) {
            if (Boolean.parseBoolean(params.get("seal"))) query.put("seal", "true");
            return new ApplicationOrigin(source, "办理台账", url("/applications/ledger", query), params);
        }
        if (!filter.keyword().isEmpty()) query.put("keyword", filter.keyword());
        if ("payments".equals(source) && user.getRole() == Role.FINANCE) {
            if (Boolean.parseBoolean(params.get("paid"))) query.put("paid", "true");
            return new ApplicationOrigin(source, "付款台账", url("/payments", query), params);
        }
        if ("approvals".equals(source)) {
            if (view.getActionableTaskId() != null) query.put("selected", view.getApplication().getId().toString());
            return new ApplicationOrigin(source, "待办审批", url("/approvals", query), params);
        }
        return new ApplicationOrigin("applications", "申请列表", filter.listUrl(filter.scope(), filter.page()), params);
    }

    /** 审批列表的搜索、翻页只改变本队列，保留待办中心或工作台的独立筛选。 */
    public record Queue(ApplicationOrigin origin) {
        public Map<String, String> params() {
            return origin == null ? Map.of() : origin.params();
        }

        public String href(String keyword, int page) {
            var query = new LinkedHashMap<>(params());
            if (!keyword.isBlank()) query.put("keyword", keyword);
            if (page > 0) query.put("page", Integer.toString(page));
            return url("/approvals", query);
        }
    }

    public String detail(Long id) {
        return url("/applications/" + id, params);
    }
}
