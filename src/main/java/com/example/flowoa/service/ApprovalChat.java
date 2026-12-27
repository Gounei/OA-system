package com.example.flowoa.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalChatRepository;
import com.example.flowoa.repository.ApprovalChatRepository.Row;
import com.example.flowoa.service.ChatService.Batch;
import com.example.flowoa.service.ChatService.Context;
import com.example.flowoa.service.ChatService.Conversation;
import com.example.flowoa.service.ChatService.Line;
import com.example.flowoa.service.ChatService.Peer;

/** 只读的个人审批会话。卡片动作仍由原审批服务锁定并校验，消息本身不授予审批权。 */
@Service
public class ApprovalChat {
    static final Peer ROOM = new Peer(ChatService.APPROVALS, "OA 审批", "系统消息", null, false, null);
    private final ApprovalChatRepository cards;
    private final ApprovalCardFields fields;
    private final NotificationService notifications;

    ApprovalChat(ApprovalChatRepository cards, ApprovalCardFields fields, NotificationService notifications) {
        this.cards = cards;
        this.fields = fields;
        this.notifications = notifications;
    }

    public record Card(Long applicationId, String title, String status, String label, Long taskId,
                       String category, String applicant, String step, String reason, String comment,
                       List<ApprovalCardFields.Field> fields, boolean canOpen) {}

    public record Revision(long total, long closed) {}

    long unread(Long actor) {
        return cards.unread(actor);
    }

    Optional<Conversation> recent(Long actor) {
        var stats = cards.summary(actor);
        if (stats.getLatest() == null) return Optional.empty();
        return cards.preview(actor, stats.getLatest()).map(n -> new Conversation(ROOM,
                ChatService.preview(n.getTitle()), n.getCreatedAt(), stats.getUnread(), stats.getFirstUnread(),
                new Revision(stats.getTotal(), stats.getClosed())));
    }

    private Line line(Long actor, Row row) {
        boolean result = ApprovalChatRepository.RESULT.equals(row.getSource());
        boolean pending = !result && row.getActionable();
        var outcome = row.getTaskStatus();
        Card card;
        if (pending || result) {
            var summary = fields.describe(row.getCategory(), row.getBusinessData(), row.getAmount(),
                    row.getStartDate(), row.getEndDate(), row.getRoomName(), row.getStartsAt(), row.getEndsAt(), row.getSeats());
            card = new Card(row.getApplicationId(), row.getSubject(), outcome.name(), outcome.getLabel(),
                    pending ? row.getTaskId() : null, row.getCategory().getLabel(), row.getApplicant(),
                    row.getStepName(), row.getReason(), result ? row.getComment() : null, summary, true);
        } else {
            // 角色池已由他人处理、审批被转交或撤回后，只留下收件人原本可见的通知摘要。
            boolean handled = actor.equals(row.getApproverId()) && (outcome == TaskStatus.APPROVED
                    || outcome == TaskStatus.REJECTED || outcome == TaskStatus.RETURNED);
            String label = outcome == TaskStatus.APPROVED ? "已同意" : outcome.getLabel();
            card = new Card(row.getApplicationId(), handled ? row.getSubject() : row.getTitle(), "CLOSED",
                    handled ? label : "无需处理", null, handled ? row.getCategory().getLabel() : null,
                    null, handled ? row.getStepName() : null, null, null, List.of(), handled);
        }
        String body = row.getTitle() + "\n" + row.getContent();
        if (result && outcome == TaskStatus.APPROVED && card.comment() != null) body += "\n" + card.comment();
        return new Line(row.getId(), false, body, row.getCreatedAt(), null, ChatService.APPROVALS, ROOM.name(), card);
    }

    private Batch slice(Long actor, List<Row> rows, boolean reverse, int size) {
        var part = rows.subList(0, Math.min(size, rows.size()));
        return new Batch(actor, (reverse ? part.reversed() : part).stream().map(r -> line(actor, r)).toList(), rows.size() > size);
    }

    Batch refresh(Long actor, List<Long> ids) {
        if (ids.isEmpty() || ids.size() > ChatService.PAGE) throw new BusinessException("请刷新审批会话");
        return slice(actor, cards.byIds(actor, ids), false, ChatService.PAGE);
    }

    Batch history(Long actor, long before) {
        return slice(actor, cards.history(actor, before, PageRequest.of(0, ChatService.PAGE + 1)), true, ChatService.PAGE);
    }

    Batch newer(Long actor, long after) {
        return slice(actor, cards.newer(actor, after, PageRequest.of(0, ChatService.PAGE + 1)), false, ChatService.PAGE);
    }

    Batch search(Long actor, String term, long before) {
        return slice(actor, cards.search(actor, ChatService.searchPattern(term), before, PageRequest.of(0, 21)), false, 20);
    }

    Context context(Long actor, long id) {
        var match = cards.line(actor, id).orElseThrow(() -> new BusinessException("当前会话中找不到这条消息"));
        var limit = PageRequest.of(0, 13);
        var before = slice(actor, cards.history(actor, id, limit), true, 12);
        var after = slice(actor, cards.newer(actor, id, limit), false, 12);
        var lines = new ArrayList<>(before.lines());
        lines.add(line(actor, match));
        lines.addAll(after.lines());
        return new Context(actor, lines, before.more(), after.more());
    }

    void read(Long actor, long through) {
        if (cards.received(actor, through) && cards.markRead(actor, through) > 0) notifications.approvalsChanged(actor);
    }
}
