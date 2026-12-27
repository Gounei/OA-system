package com.example.flowoa.service;

import static com.example.flowoa.service.ChatService.line;
import static com.example.flowoa.service.ChatService.slice;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.CompanyMessage;
import com.example.flowoa.domain.CompanyReadCursor;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.CompanyMessageRepository;
import com.example.flowoa.repository.CompanyReadCursorRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.service.ChatService.Batch;
import com.example.flowoa.service.ChatService.Context;
import com.example.flowoa.service.ChatService.Conversation;
import com.example.flowoa.service.ChatService.Peer;
import com.example.flowoa.service.ChatService.Readers;

@Service
@Transactional(readOnly = true)
public class CompanyChatService {
    private final CompanyMessageRepository messages;
    private final CompanyReadCursorRepository cursors;
    private final EmployeeRepository employees;
    private final ApplicationEventPublisher events;

    public CompanyChatService(CompanyMessageRepository messages, CompanyReadCursorRepository cursors,
                              EmployeeRepository employees, ApplicationEventPublisher events) {
        this.events = events;
        this.messages = messages;
        this.cursors = cursors;
        this.employees = employees;
    }

    public Peer room() {
        return new Peer(ChatService.COMPANY, "全员群", null, null, true, employees.countByEnabledTrue());
    }

    public Conversation recent(Long actor) {
        var group = room();
        var last = messages.latest();
        if (last.isEmpty()) return new Conversation(group, "", null, 0, null);
        var message = last.get();
        String name = actor.equals(message.senderId()) ? "我" : message.senderName();
        var unread = pending(actor);
        return new Conversation(group, name + "：" + ChatService.preview(message.body()),
                message.sentAt(), unread.getTotal(), unread.getFirstId());
    }

    private CompanyMessageRepository.Unread pending(Long actor) {
        return cursors.findById(actor)
                .map(c -> messages.unread(actor, c.getMessageAt(), c.getMessageId()))
                .orElseGet(() -> messages.unread(actor, null, 0));
    }

    public long unread(Long actor) {
        return pending(actor).getTotal();
    }

    public long seenThrough(Long actor) {
        return cursors.findById(actor).map(CompanyReadCursor::getMessageId).orElse(0L);
    }

    public List<Readers> readers(Long actor) {
        return cursors.readers(actor).stream().map(r -> new Readers(r.getFirstId(), r.getThrough(), r.getTotal())).toList();
    }

    public Batch history(Long actor, long before) {
        return slice(actor, messages.history(before, PageRequest.of(0, ChatService.PAGE + 1)), true, ChatService.PAGE);
    }

    public Batch newer(Long actor, long after) {
        return slice(actor, messages.newer(after, PageRequest.of(0, ChatService.PAGE + 1)), false, ChatService.PAGE);
    }

    public Batch search(Long actor, String keyword, long before) {
        var matches = messages.search(ChatService.searchPattern(keyword), before, PageRequest.of(0, 21));
        return slice(actor, matches, false, 20);
    }

    public Context context(Long actor, long id) {
        var target = messages.line(id).orElseThrow(() -> new BusinessException("当前会话中找不到这条消息"));
        int size = 12;
        var limit = PageRequest.of(0, size + 1);
        var older = slice(actor, messages.history(id, limit), true, size);
        var newer = slice(actor, messages.newer(id, limit), false, size);
        var lines = new ArrayList<>(older.lines());
        lines.add(line(actor, target));
        lines.addAll(newer.lines());
        return new Context(actor, lines, older.more(), newer.more());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public long send(Long actor, String text, String clientId) {
        String value = ChatService.validateMessage(text, clientId);
        var sender = employees.findByIdForUpdate(actor).filter(Employee::isEnabled)
                .orElseThrow(() -> new BusinessException("账号已停用或不存在，无法发送消息"));
        var previous = messages.findBySenderIdAndClientId(actor, clientId);
        if (previous.isPresent()) {
            var sent = previous.get();
            if (!sent.getBody().equals(value)) throw new BusinessException("发送失败，请重试");
            return sent.getId();
        }
        // 与两端数据库的微秒精度对齐。时钟回拨时沿用上一条的时间，同一微秒内由 ID 排序。
        messages.advanceClock(LocalDateTime.now().truncatedTo(ChronoUnit.MICROS));
        var id = messages.save(new CompanyMessage(sender, clientId, value, messages.lastSentAt())).getId();
        events.publishEvent(ChatUpdates.Change.ALL);
        return id;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void read(Long actor, long through) {
        var reader = employees.findByIdForUpdate(actor).filter(Employee::isEnabled)
                .orElseThrow(() -> new BusinessException("账号已停用或不存在"));
        var target = messages.findById(through);
        // 全员群以账号创建时间为入群边界。此前的记录可检索，但不产生未读或回执。
        if (target.isEmpty() || actor.equals(target.get().getSender().getId())
                || target.get().getSentAt().isBefore(reader.getCreatedAt())) return;
        var existing = cursors.findById(actor);
        long previous = existing.map(CompanyReadCursor::getMessageId).orElse(0L);
        var cursor = existing.orElseGet(() -> new CompanyReadCursor(reader));
        cursor.advance(target.get(), LocalDateTime.now().truncatedTo(ChronoUnit.MICROS));
        if (cursor.getMessageId() == previous) return;
        cursors.save(cursor);
        events.publishEvent(new ChatUpdates.Change(actor, ChatService.COMPANY));
    }
}
