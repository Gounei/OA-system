package com.example.flowoa.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.TodoService;

@Controller
public class TodoController {
    private final TodoService todos;

    public TodoController(TodoService todos) {
        this.todos = todos;
    }

    @GetMapping("/todos")
    public String inbox(@AuthenticationPrincipal OaUserDetails user,
                        @RequestParam(defaultValue = "all") String kind,
                        @RequestParam(defaultValue = "0") int page, Model model) {
        var inbox = todos.inbox(user, kind, page);
        model.addAttribute("todoSummary", inbox.summary());
        model.addAttribute("todoCount", inbox.summary().total());
        model.addAttribute("filters", inbox.filters());
        model.addAttribute("selected", inbox.selected());
        model.addAttribute("items", inbox.items());
        model.addAttribute("pages", PageSupport.numbers(inbox.items()));
        return "todos";
    }
}
