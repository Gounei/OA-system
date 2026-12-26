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

    @GetMapping({"/chat", "/chat/company", "/chat/{peer}"})
    public String chat(@AuthenticationPrincipal OaUserDetails user, @PathVariable(required = false) Long peer, Model model) {
        model.addAttribute("peer", chat.peer(user.getId(), peer == null ? ChatService.COMPANY : peer));
        return "chat";
    }
}
