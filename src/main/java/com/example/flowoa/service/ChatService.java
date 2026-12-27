package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.example.flowoa.domain.DirectMessage;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ChatLine;
import com.example.flowoa.repository.DirectMessageRepository;
import com.example.flowoa.repository.EmployeeRepository;

@Service
@Transactional(readOnly = true)
public class ChatService {
    // 员工主键均为正数。0 只在会话接口中代表固定的全员群。
    public static final long COMPANY = 0L;
    public static final long APPROVALS = -1L;
    static final int PAGE = 40;
    private final DirectMessageRepository messages;
    private final EmployeeRepository employees;
    private final CompanyChatService company;
    private final ApprovalChat approvals;
    private final ApplicationEventPublisher events;

    public ChatService(DirectMessageRepository messages, EmployeeRepository employees, CompanyChatService company,
                       ApprovalChat approvals, ApplicationEventPublisher events) {
        this.approvals = approvals;
        this.events = events;
        this.messages = messages;
        this.employees = employees;
        this.company = company;
    }

    public record Peer(Long id, String name, String department, String position, boolean enabled, Long memberCount) {
        static Peer of(Employee employee) {
            return new Peer(employee.getId(), employee.getFullName(), employee.getDepartment().getName(),
                    employee.getPosition(), employee.isEnabled(), null);
        }

        public String subtitle() {
            if (memberCount != null) return memberCount + " 人";
            return position == null || position.isBlank() ? department : department + " · " + position;
        }
    }

    public record Conversation(Peer peer, String preview, LocalDateTime time, long unread, Long firstUnread,
                               @JsonInclude(JsonInclude.Include.NON_NULL) ApprovalChat.Revision revision) {
        public Conversation(Peer peer, String preview, LocalDateTime time, long unread, Long firstUnread) {
            this(peer, preview, time, unread, firstUnread, null);
        }
    }
    public record Line(long id, boolean mine, String body, LocalDateTime time, String clientId,
                       long senderId, String senderName,
                       @JsonInclude(JsonInclude.Include.NON_NULL) ApprovalChat.Card result) {}
    public record Batch(Long actor, List<Line> lines, boolean more) {}
    public record Context(Long actor, List<Line> lines, boolean older, boolean newer) {}
    public record Readers(long firstId, long through, long count) {}
    public record Sync(Long actor, List<Conversation> chats, Batch batch, long readThrough, long seenThrough,
                       boolean moreNew, List<Readers> readers) {}

    public long unread(Long actor) {
        return messages.countByRecipientIdAndReadAtIsNull(actor) + company.unread(actor) + approvals.unread(actor);
    }

    public Peer peer(Long actor, Long peer) {
        if (peer == APPROVALS) return ApprovalChat.ROOM;
        if (peer == COMPANY) return company.room();
        if (actor.equals(peer)) throw new BusinessException("请选择其他同事");
        var employee = employees.findById(peer).orElseThrow(() -> new BusinessException("找不到该同事"));
        if (!employee.isEnabled() && messages.history(actor, peer, Long.MAX_VALUE, PageRequest.of(0, 1)).isEmpty()) {
            throw new BusinessException("该账号已停用");
        }
        return Peer.of(employee);
    }

    static String preview(String body) {
        return body.codePointCount(0, body.length()) > 60 ? body.substring(0, body.offsetByCodePoints(0, 60)) + "…" : body;
    }

    private List<Conversation> recent(Long actor) {
        var counts = messages.unread(actor).stream().collect(Collectors.toMap(
                DirectMessageRepository.Unread::getPeer, count -> count));
        var result = new LinkedHashMap<Long, Conversation>();
        result.put(COMPANY, company.recent(actor));
        approvals.recent(actor).ifPresent(room -> result.put(APPROVALS, room));
        for (var m : messages.latest(actor)) {
            if (result.containsKey(m.getPeer())) continue;
            var peer = new Peer(m.getPeer(), m.getName(), m.getDepartment(), m.getPosition(), m.getEnabled(), null);
            var unread = counts.get(peer.id());
            String prefix = actor.equals(m.getAuthor()) ? "我：" : "";
            result.put(peer.id(), new Conversation(peer, prefix + preview(m.getBody()),
                    m.getSent(), unread == null ? 0 : unread.getTotal(), unread == null ? null : unread.getFirstId()));
        }
        return List.copyOf(result.values());
    }

    public Sync sync(Long actor, Long peer, long after) {
        return sync(actor, peer, after, false);
    }

    /**
     * 旧客户端以 0 表示最近一页。续传客户端首次不带 after，从首条未读开始补齐；
     * 已初始化但尚无消息的会话明确提交 after=0，离线期间超过一页也不会跳过。
     */
    public Sync sync(Long actor, Long peer, Long after, boolean resume) {
        if (peer == null) return new Sync(actor, recent(actor), null, 0, 0, false, List.of());
        if (after != null && after < 0) throw new BusinessException("请重新打开对话");
        boolean tail = after != null && (after > 0 || resume);
        var batch = tail ? newer(actor, peer, after) : history(actor, peer, Long.MAX_VALUE);
        // 先读消息页，再查未读边界，避免首屏两次查询之间集中到达的消息被当成历史。
        var chats = recent(actor);
        boolean moreNew = tail && batch.more();
        if (!tail && resume && batch.more()) {
            long first = chats.stream().filter(c -> c.peer().id().equals(peer) && c.firstUnread() != null)
                    .mapToLong(Conversation::firstUnread).findFirst().orElse(Long.MAX_VALUE);
            if (first < batch.lines().getFirst().id()) {
                var unread = newer(actor, peer, first - 1);
                boolean older = !history(actor, peer, first).lines().isEmpty();
                batch = new Batch(actor, unread.lines(), older);
                moreNew = unread.more();
            }
        }
        if (peer == COMPANY) {
            return new Sync(actor, chats, batch, 0, company.seenThrough(actor), moreNew, company.readers(actor));
        }
        if (peer == APPROVALS) {
            // 通知中心允许跳读单条，不能把最新已读当作此前所有消息的回执。
            long seen = chats.stream().filter(c -> c.peer().id() == APPROVALS && c.firstUnread() != null)
                    .mapToLong(c -> c.firstUnread() - 1).findFirst().orElse(0);
            return new Sync(actor, chats, batch, 0, seen, moreNew, List.of());
        }
        var progress = messages.progress(actor, peer);
        return new Sync(actor, chats, batch, progress.getReadThrough(), progress.getSeenThrough(), moreNew, List.of());
    }

    public Batch approvalCards(Long actor, List<Long> ids) {
        return approvals.refresh(actor, ids);
    }

    public Batch history(Long actor, Long peer, long before) {
        if (peer == APPROVALS) return approvals.history(actor, before);
        if (peer == COMPANY) return company.history(actor, before);
        return slice(actor, messages.history(actor, peer, before, PageRequest.of(0, PAGE + 1)), true, PAGE);
    }

    public Batch newer(Long actor, Long peer, long after) {
        if (peer == APPROVALS) return approvals.newer(actor, after);
        if (peer == COMPANY) return company.newer(actor, after);
        return slice(actor, messages.newer(actor, peer, after, PageRequest.of(0, PAGE + 1)), false, PAGE);
    }

    public Batch search(Long actor, Long peer, String keyword, long before) {
        if (peer == APPROVALS) return approvals.search(actor, keyword, before);
        if (peer == COMPANY) return company.search(actor, keyword, before);
        return slice(actor, messages.search(actor, peer, searchPattern(keyword), before, PageRequest.of(0, 21)), false, 20);
    }

    static String searchPattern(String keyword) {
        String term = keyword == null ? "" : keyword.strip().toLowerCase(Locale.ROOT);
        if (term.isBlank() || term.length() > 100) throw new BusinessException("请输入 1 至 100 个字符");
        return "%" + term.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    public Context context(Long actor, Long peer, long id) {
        if (peer == APPROVALS) return approvals.context(actor, id);
        if (peer == COMPANY) return company.context(actor, id);
        var target = messages.inConversation(actor, peer, id)
                .orElseThrow(() -> new BusinessException("当前会话中找不到这条消息"));
        int size = 12;
        var limit = PageRequest.of(0, size + 1);
        var older = slice(actor, messages.history(actor, peer, id, limit), true, size);
        var newer = slice(actor, messages.newer(actor, peer, id, limit), false, size);
        var lines = new ArrayList<>(older.lines());
        lines.add(line(actor, target));
        lines.addAll(newer.lines());
        return new Context(actor, lines, older.more(), newer.more());
    }

    static Batch slice(Long actor, List<ChatLine> records, boolean reverse, int size) {
        var part = records.subList(0, Math.min(records.size(), size));
        return new Batch(actor, (reverse ? part.reversed() : part).stream()
                .map(m -> line(actor, m)).toList(), records.size() > size);
    }

    static Line line(Long actor, ChatLine message) {
        boolean mine = actor.equals(message.senderId());
        return new Line(message.id(), mine, message.body(), message.sentAt(),
                mine ? message.clientId() : null, message.senderId(), message.senderName(), null);
    }

    static String validateMessage(String text, String clientId) {
        String value = text == null ? "" : text.strip();
        if (value.isBlank() || value.length() > 2000) throw new BusinessException("请输入 1 至 2000 个字符");
        if (clientId == null || !clientId.matches("[a-z0-9-]{1,36}")) {
            throw new BusinessException("消息未发送，请重试");
        }
        return value;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public long send(Long actor, Long peer, String text, String clientId) {
        if (peer == APPROVALS) throw new BusinessException("审批消息仅由系统发送");
        if (peer == COMPANY) return company.send(actor, text, clientId);
        if (actor.equals(peer)) throw new BusinessException("请重新选择同事后发送");
        String value = validateMessage(text, clientId);
        // 固定顺序锁定双方，防止并发重试与同一会话的消息逆序提交。
        var first = available(Math.min(actor, peer));
        var last = available(Math.max(actor, peer));
        var previous = messages.findBySenderIdAndClientId(actor, clientId);
        if (previous.isPresent()) {
            var sent = previous.get();
            if (!sent.getRecipient().getId().equals(peer) || !sent.getBody().equals(value)) {
                throw new BusinessException("发送失败，请重试");
            }
            return sent.getId();
        }
        var message = new DirectMessage();
        message.setSender(actor < peer ? first : last);
        message.setRecipient(actor < peer ? last : first);
        message.setClientId(clientId);
        // 同一方向的发送时间保持单调。同一微秒内的多条消息用主键区分。
        var now = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
        var latest = messages.findFirstBySenderIdAndRecipientIdOrderByIdDesc(actor, peer);
        message.setSentAt(latest.map(DirectMessage::getSentAt).filter(t -> t.isAfter(now)).orElse(now));
        message.setBody(value);
        var id = messages.save(message).getId();
        events.publishEvent(new ChatUpdates.Change(actor, peer));
        return id;
    }

    private Employee available(long id) {
        return employees.findByIdForUpdate(id).filter(Employee::isEnabled)
                .orElseThrow(() -> new BusinessException("账号已停用或不存在，无法发送消息"));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void read(Long actor, Long peer, long through) {
        if (peer == APPROVALS) {
            approvals.read(actor, through);
            return;
        }
        if (peer == COMPANY) {
            company.read(actor, through);
            return;
        }
        // 时间取自当前会话实际收到的消息，不采信浏览器时钟。
        messages.findByIdAndSenderIdAndRecipientId(through, peer, actor).ifPresent(anchor -> {
            var now = LocalDateTime.now();
            var sent = anchor.getSentAt();
            if (messages.markRead(actor, peer, through, sent, now.isBefore(sent) ? sent : now) > 0) {
                events.publishEvent(new ChatUpdates.Change(actor, peer));
            }
        });
    }
}
