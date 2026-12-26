package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.DirectMessage;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.DirectMessageRepository;
import com.example.flowoa.repository.EmployeeRepository;

@Service
@Transactional(readOnly = true)
public class ChatService {
    private static final int PAGE = 40;
    private final DirectMessageRepository messages;
    private final EmployeeRepository employees;

    public ChatService(DirectMessageRepository messages, EmployeeRepository employees) {
        this.messages = messages;
        this.employees = employees;
    }

    public record Person(Long id, String name, String department, String position, boolean enabled) {
        static Person of(Employee employee) {
            return new Person(employee.getId(), employee.getFullName(), employee.getDepartment().getName(),
                    employee.getPosition(), employee.isEnabled());
        }
    }

    public record Conversation(Person peer, String preview, LocalDateTime time, long unread) {}
    public record Line(long id, boolean mine, String body, LocalDateTime time) {}
    public record Batch(List<Line> lines, boolean more) {}
    public record Sync(Long actor, List<Conversation> chats, Batch batch, long readThrough) {}

    public Person person(Long actor, Long peer) {
        if (actor.equals(peer)) throw new BusinessException("请选择其他同事");
        var employee = employees.findById(peer).orElseThrow(() -> new BusinessException("找不到该同事"));
        if (!employee.isEnabled() && messages.history(actor, peer, Long.MAX_VALUE, PageRequest.of(0, 1)).isEmpty()) {
            throw new BusinessException("该账号已停用");
        }
        return Person.of(employee);
    }

    private List<Conversation> recent(Long actor) {
        var counts = messages.unread(actor).stream().collect(Collectors.toMap(
                DirectMessageRepository.Unread::getPeer, DirectMessageRepository.Unread::getTotal));
        var result = new LinkedHashMap<Long, Conversation>();
        for (var m : messages.latest(actor)) {
            boolean mine = actor.equals(m.getSender().getId());
            var peer = mine ? m.getRecipient() : m.getSender();
            if (result.containsKey(peer.getId())) continue;
            String body = m.getBody();
            if (body.codePointCount(0, body.length()) > 60) body = body.substring(0, body.offsetByCodePoints(0, 60)) + "…";
            result.put(peer.getId(), new Conversation(Person.of(peer), (mine ? "我：" : "") + body,
                    m.getSentAt(), counts.getOrDefault(peer.getId(), 0L)));
        }
        return List.copyOf(result.values());
    }

    public Sync sync(Long actor, Long peer, long after) {
        if (peer == null) return new Sync(actor, recent(actor), null, 0);
        var batch = after == 0 ? history(actor, peer, Long.MAX_VALUE)
                : slice(actor, messages.newer(actor, peer, after, PageRequest.of(0, PAGE + 1)), false);
        return new Sync(actor, recent(actor), batch, messages.readThrough(actor, peer));
    }

    public Batch history(Long actor, Long peer, long before) {
        return slice(actor, messages.history(actor, peer, before, PageRequest.of(0, PAGE + 1)), true);
    }

    private Batch slice(Long actor, List<DirectMessage> records, boolean reverse) {
        var part = records.subList(0, Math.min(records.size(), PAGE));
        var lines = (reverse ? part.reversed() : part).stream().map(m -> new Line(m.getId(),
                actor.equals(m.getSender().getId()), m.getBody(), m.getSentAt())).toList();
        return new Batch(lines, records.size() > PAGE);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public long send(Long actor, Long peer, String text, String clientId) {
        String value = text == null ? "" : text.strip();
        if (value.isBlank() || value.length() > 2000) throw new BusinessException("请输入 1 至 2000 个字符");
        if (actor.equals(peer) || clientId == null || !clientId.matches("[a-z0-9-]{1,36}")) {
            throw new BusinessException("请重新选择同事后发送");
        }
        // 固定顺序锁定双方，防止并发重试与同一会话的消息逆序提交。
        var first = available(Math.min(actor, peer));
        var last = available(Math.max(actor, peer));
        var previous = messages.findBySenderIdAndClientId(actor, clientId);
        if (previous.isPresent()) {
            var sent = previous.get();
            if (!sent.getRecipient().getId().equals(peer) || !sent.getBody().equals(value)) {
                throw new BusinessException("消息编号已使用，请重新发送");
            }
            return sent.getId();
        }
        var message = new DirectMessage();
        message.setSender(actor < peer ? first : last);
        message.setRecipient(actor < peer ? last : first);
        message.setClientId(clientId);
        message.setSentAt(LocalDateTime.now());
        message.setBody(value);
        return messages.save(message).getId();
    }

    private Employee available(long id) {
        return employees.findByIdForUpdate(id).filter(Employee::isEnabled)
                .orElseThrow(() -> new BusinessException("账号已停用或不存在，无法发送消息"));
    }

    @Transactional
    public void read(Long actor, Long peer, long through) {
        messages.markRead(actor, peer, through, LocalDateTime.now());
    }
}
