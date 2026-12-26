package com.example.flowoa.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ChatService;

@Controller
public class ChatController {
    private final ChatService chat;

    public ChatController(ChatService chat) {
        this.chat = chat;
    }

    @GetMapping({"/chat", "/chat/{peer}"})
    public String chat(@AuthenticationPrincipal OaUserDetails user, @PathVariable(required = false) Long peer, Model model) {
        if (peer != null) model.addAttribute("peer", chat.person(user.getId(), peer));
        return "chat";
    }
}
