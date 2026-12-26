package com.example.flowoa.web;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ChatService;
import com.example.flowoa.service.SecuritySettingsService;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

@RestController
@RequestMapping("/api/chat")
public class ChatApiController {
    private final ChatService chat;
    private final SecuritySettingsService settings;

    public ChatApiController(ChatService chat, SecuritySettingsService settings) {
        this.chat = chat;
        this.settings = settings;
    }

    // 随现有会话同步刷新查看人水印，不把身份标记写入消息或发给对方。
    public record ChatSync(@JsonUnwrapped ChatService.Sync data, String watermark) {}

    @GetMapping
    public ChatSync sync(@RequestAttribute("currentProfile") OaUserDetails viewer,
            @RequestParam(required = false) Long peer, @RequestParam(required = false) Long after,
            @RequestParam(defaultValue = "false") boolean resume) {
        return new ChatSync(chat.sync(viewer.getId(), peer, after, resume),
                settings.chatWatermarkEnabled() ? viewer.getWatermarkLabel() : null);
    }

    // 检索词可能包含私聊正文，仅通过 POST 请求体传递。
    @PostMapping("/{peer}/search")
    public ChatService.Batch search(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long peer,
                                    @RequestParam String q, @RequestParam(required = false) Long before) {
        return chat.search(user.getId(), peer, q, before == null ? Long.MAX_VALUE : before);
    }

    @GetMapping("/{peer}/context")
    public ChatService.Context context(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long peer,
                                       @RequestParam long messageId) {
        return chat.context(user.getId(), peer, messageId);
    }

    @GetMapping("/{peer}/newer")
    public ChatService.Batch newer(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long peer,
                                   @RequestParam long after) {
        return chat.newer(user.getId(), peer, after);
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
