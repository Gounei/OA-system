package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.RoomBooking;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalChatRepository;
import com.example.flowoa.repository.ApprovalChatRepository.Row;
import com.example.flowoa.repository.RoomBookingRepository;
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
    private final RoomBookingRepository rooms;

    ApprovalChat(ApprovalChatRepository cards, ApprovalCardFields fields, NotificationService notifications,
                 RoomBookingRepository rooms) {
        this.cards = cards;
        this.fields = fields;
        this.notifications = notifications;
        this.rooms = rooms;
    }

    public record Card(Long applicationId, String title, String status, String label, Long taskId,
                       String category, String applicant, String step, String reason, String comment,
                       List<ApprovalCardFields.Field> fields, boolean canOpen, String holdError, Long approveUntil) {}

    public record Revision(long total, long closed, long latest) {}

    long unread(Long actor) {
        return cards.unread(actor);
    }

    Optional<Conversation> recent(Long actor) {
        var stats = cards.summary(actor);
        if (stats.getLatest() == null) return Optional.empty();
        return cards.preview(actor, stats.getLatest()).map(n -> new Conversation(ROOM,
                ChatService.preview(n.getTitle()), n.getCreatedAt(), stats.getUnread(), stats.getFirstUnread(),
                new Revision(stats.getTotal(), stats.getClosed(), stats.getLatest())));
    }

    private Line line(Long actor, Row row, RoomBooking booking, LocalDateTime now) {
        boolean result = ApprovalChatRepository.RESULT.equals(row.getSource());
        boolean pending = !result && row.getActionable();
        var outcome = row.getTaskStatus();
        Card card;
        if (pending || result) {
            var summary = fields.describe(row.getCategory(), row.getBusinessData(), row.getAmount(),
                    row.getStartDate(), row.getEndDate(), row.getRoomName(), row.getStartsAt(), row.getEndsAt(), row.getSeats());
            String label = pending && row.getReminded() ? "催办提醒" : outcome.getLabel();
            String holdError = null;
            Long approveUntil = null;
            if (pending && row.getCategory() == ApplicationType.ROOM) {
                holdError = booking == null ? "未找到预约记录" : booking.holdError(now);
                if (holdError == null) {
                    approveUntil = booking.holdDeadlineMillis();
                } else {
                    // 保留详情入口，按原单规则退回补正或驳回，失效预约不再提供快捷同意。
                    label = "预约失效";
                }
            }
            card = new Card(row.getApplicationId(), row.getSubject(), outcome.name(), label,
                    pending && holdError == null ? row.getTaskId() : null, row.getCategory().getLabel(), row.getApplicant(),
                    row.getStepName(), row.getReason(), result ? row.getComment() : null, summary, true, holdError, approveUntil);
        } else {
            // 角色池已由他人处理、审批被转交或撤回后，只留下收件人原本可见的通知摘要。
            boolean handled = actor.equals(row.getApproverId()) && (outcome == TaskStatus.APPROVED
                    || outcome == TaskStatus.REJECTED || outcome == TaskStatus.RETURNED);
            String label = outcome == TaskStatus.APPROVED ? "已同意" : outcome.getLabel();
            card = new Card(row.getApplicationId(), handled ? row.getSubject() : row.getTitle(), "CLOSED",
                    handled ? label : "无需处理", null, handled ? row.getCategory().getLabel() : null,
                    null, handled ? row.getStepName() : null, null, null, List.of(), handled, null, null);
        }
        String body = row.getTitle() + "\n" + row.getContent();
        if (result && outcome == TaskStatus.APPROVED && card.comment() != null) body += "\n" + card.comment();
        return new Line(row.getId(), false, body, row.getCreatedAt(), null, ChatService.APPROVALS, ROOM.name(), card);
    }

    private List<Line> lines(Long actor, List<Row> rows) {
        // 只对当前页待办预约批量复核，使用与详情页和终审相同的时段与原会议校验。
        var ids = rows.stream().filter(r -> r.getCategory() == ApplicationType.ROOM && r.getActionable())
                .map(Row::getApplicationId).distinct().toList();
        Map<Long, RoomBooking> bookings = ids.isEmpty() ? Map.of() : rooms.findByApplicationIdIn(ids).stream()
                .collect(Collectors.toMap(RoomBooking::getApplicationId, Function.identity()));
        var now = LocalDateTime.now();
        return rows.stream().map(r -> line(actor, r, bookings.get(r.getApplicationId()), now)).toList();
    }

    private Batch slice(Long actor, List<Row> rows, boolean reverse, int size) {
        var part = rows.subList(0, Math.min(size, rows.size()));
        return new Batch(actor, lines(actor, reverse ? part.reversed() : part), rows.size() > size);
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
        var before = cards.history(actor, id, limit);
        var after = cards.newer(actor, id, limit);
        var window = new ArrayList<>(before.subList(0, Math.min(12, before.size())).reversed());
        window.add(match);
        window.addAll(after.subList(0, Math.min(12, after.size())));
        return new Context(actor, lines(actor, window), before.size() > 12, after.size() > 12);
    }

    void read(Long actor, long through) {
        if (cards.received(actor, through) && cards.markRead(actor, through) > 0) notifications.approvalsChanged(actor);
    }
}
