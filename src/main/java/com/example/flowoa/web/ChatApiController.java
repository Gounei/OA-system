package com.example.flowoa.web;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ChatService;
import com.example.flowoa.service.ChatUpdates;
import com.example.flowoa.service.SecuritySettingsService;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

@RestController
@RequestMapping("/api/chat")
public class ChatApiController {
    private final ChatService chat;
    private final ChatUpdates updates;
    private final SecuritySettingsService settings;

    public ChatApiController(ChatService chat, SecuritySettingsService settings, ChatUpdates updates) {
        this.updates = updates;
        this.chat = chat;
        this.settings = settings;
    }

    @GetMapping(value = "/updates", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> updates(@RequestAttribute("currentProfile") OaUserDetails viewer,
                                               HttpSession session) throws IOException {
        var stream = updates.subscribe(viewer.getId(), session.getId());
        if (stream == null) return ResponseEntity.noContent().build();
        return ResponseEntity.ok().header("X-Accel-Buffering", "no").body(stream);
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

    @GetMapping("/approvals/cards")
    public ChatService.Batch approvalCards(@AuthenticationPrincipal OaUserDetails user, @RequestParam List<Long> ids) {
        return chat.approvalCards(user.getId(), ids);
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
