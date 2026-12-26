package com.example.flowoa.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.WorkspaceSearchService;
import com.example.flowoa.service.WorkspaceSearchService.Scope;

@Controller
public class WorkspaceSearchController {
    private final WorkspaceSearchService search;

    public WorkspaceSearchController(WorkspaceSearchService search) {
        this.search = search;
    }

    @GetMapping("/search")
    public String index(@AuthenticationPrincipal OaUserDetails user, @RequestParam(defaultValue = "") String q,
                        @RequestParam(defaultValue = "all") String type, @RequestParam(defaultValue = "0") int page,
                        Model model) {
        var results = search.search(user, q, type, page);
        model.addAttribute("searchQuery", results.query());
        model.addAttribute("searchType", results.scope().getKey());
        model.addAttribute("results", results);
        model.addAttribute("scopes", Scope.values());
        if (results.scope() != Scope.ALL && !results.sections().isEmpty()) {
            model.addAttribute("pages", PageSupport.numbers(results.sections().getFirst().items()));
        }
        return "search";
    }
}
