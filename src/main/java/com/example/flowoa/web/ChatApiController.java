package com.example.flowoa.web;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ChatService;

@RestController
@RequestMapping("/api/chat")
public class ChatApiController {
    private final ChatService chat;

    public ChatApiController(ChatService chat) {
        this.chat = chat;
    }

    @GetMapping
    public ChatService.Sync sync(@AuthenticationPrincipal OaUserDetails user,
            @RequestParam(required = false) Long peer, @RequestParam(defaultValue = "0") long after) {
        return chat.sync(user.getId(), peer, after);
    }

    @GetMapping("/{peer}/history")
    public ChatService.Batch history(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long peer,
                                     @RequestParam long before) {
        return chat.history(user.getId(), peer, before);
    }

    @PostMapping("/{peer}/send")
    public Map<String, Long> send(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long peer,
                                  @RequestParam String body, @RequestParam String clientId) {
        return Map.of("id", chat.send(user.getId(), peer, body, clientId));
    }

    @PostMapping("/{peer}/read")
    public ResponseEntity<Void> read(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long peer,
                                     @RequestParam long through) {
        chat.read(user.getId(), peer, through);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<?> failed(BusinessException error) {
        return ResponseEntity.badRequest().body(Map.of("error", error.getMessage()));
    }
}
