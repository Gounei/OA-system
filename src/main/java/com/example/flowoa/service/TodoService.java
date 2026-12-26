package com.example.flowoa.service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.Role;
import com.example.flowoa.repository.TodoRepository;
import com.example.flowoa.repository.TodoRepository.Criteria;
import com.example.flowoa.security.OaUserDetails;

@Service
@Transactional(readOnly = true)
public class TodoService {
    private static final int PAGE_SIZE = 10;
    private static final Criteria DEFAULT = new Criteria("", "all", "priority");
    private final TodoRepository queue;
    private final FulfillmentService fulfillment;
    private final ExecutionService execution;

    public TodoService(TodoRepository queue, FulfillmentService fulfillment, ExecutionService execution) {
        this.queue = queue;
        this.fulfillment = fulfillment;
        this.execution = execution;
    }

    public record Summary(long total, long approval, long correction, long payment,
                          long receipt, long seal, long invitation, long task, long bulletin) {}
    public record Item(String kind, String label, String title, String description, String action, String url,
                       LocalDateTime time, boolean urgent, long id) {
        public String timeLabel() {
            return switch (kind) {
                case "invitation" -> "开始";
                case "task" -> "截止";
                case "bulletin" -> "发布";
                case "correction" -> "退回";
                case "approval" -> "转入";
                default -> "通过";
            };
        }

        public String key() { return kind + "-" + id; }
    }
    public record Overview(Summary summary, List<Item> items, List<Filter> filters, Filter selected) {}
    public record Filter(String kind, String label, long count) {}
    public record Quick(long revision, String note, String time, String venue) {}
    public record Inbox(Summary summary, List<Filter> filters, Filter selected, Page<Item> items,
                        Map<String, Quick> actions) {}

    private record Snapshot(LocalDateTime now, Summary summary, List<Long> openIds) {}

    public Summary summary(OaUserDetails user) {
        return snapshot(user).summary();
    }

    public List<Item> preview(OaUserDetails user, int limit) {
        return overview(user, limit).items();
    }

    public Overview overview(OaUserDetails user, int limit) {
        return overview(user, limit, "all");
    }

    public Overview overview(OaUserDetails user, int limit, String kind) {
        var state = snapshot(user);
        var options = filters(user, state.summary()).stream()
                .filter(f -> "all".equals(f.kind()) || f.count() > 0).toList();
        var selected = select(options, kind);
        var items = selected.count() == 0 || limit <= 0 ? List.<Item>of()
                : items(user, state, DEFAULT, selected.kind(), 0, limit);
        return new Overview(state.summary(), items, options, selected);
    }

    private Filter select(List<Filter> options, String kind) {
        return options.stream().filter(f -> f.kind().equals(kind)).findFirst().orElse(options.getFirst());
    }

    private List<Filter> filters(OaUserDetails user, Summary summary) {
        var filters = new ArrayList<Filter>();
        filters.add(new Filter("all", "全部", summary.total()));
        if (user.getRole() != Role.EMPLOYEE || summary.approval() > 0)
            filters.add(new Filter("approval", "待审批", summary.approval()));
        filters.add(new Filter("correction", "待补正", summary.correction()));
        if (user.getRole() == Role.FINANCE)
            filters.add(new Filter("payment", "待登记付款", summary.payment()));
        filters.add(new Filter("receipt", "待收货", summary.receipt()));
        if (execution.isCustodian(user.getUsername()))
            filters.add(new Filter("seal", "待用印", summary.seal()));
        filters.add(new Filter("invitation", "待回复日程", summary.invitation()));
        filters.add(new Filter("task", "我的任务", summary.task()));
        filters.add(new Filter("bulletin", "待签收", summary.bulletin()));
        return filters;
    }

    public Inbox inbox(OaUserDetails user, String kind, int page) {
        return inbox(user, kind, page, DEFAULT);
    }

    public Inbox inbox(OaUserDetails user, String kind, int page, Criteria criteria) {
        var state = snapshot(user);
        var options = filters(user, state.summary());
        if (criteria.narrowed() && state.summary().total() > 0) {
            var counts = new HashMap<String, Long>();
            long total = 0;
            for (var result : queue.matching(user, state.now(), state.openIds(), criteria)) {
                counts.put(result.kind(), result.amount());
                total += result.amount();
            }
            counts.put("all", total);
            options = options.stream().map(f -> new Filter(f.kind(), f.label(), counts.getOrDefault(f.kind(), 0L))).toList();
        }
        var selected = select(options, kind);
        int last = (int) ((selected.count() - 1) / PAGE_SIZE);
        var request = PageRequest.of(Math.clamp(page, 0, last), PAGE_SIZE);
        var entries = selected.count() == 0 ? List.<Item>of()
                : items(user, state, criteria, selected.kind(), Math.toIntExact(request.getOffset()), PAGE_SIZE);
        return new Inbox(state.summary(), options, selected, new PageImpl<>(entries, request, selected.count()),
                actions(user.getId(), entries, state.now()));
    }

    private Map<String, Quick> actions(Long actor, List<Item> items, LocalDateTime now) {
        var result = new HashMap<String, Quick>();
        var tasks = items.stream().filter(i -> i.kind().equals("task")).map(Item::id).toList();
        var meetings = items.stream().filter(i -> i.kind().equals("invitation")).map(Item::id).toList();
        for (var task : queue.notes(actor, tasks)) {
            // 两次查询之间如果转交或内容已变，用户仍可通过详情核对最新状态。
            if (items.stream().anyMatch(i -> i.key().equals("task-" + task.id())
                    && i.title().equals(task.title()) && i.time().equals(task.dueAt()))) {
                result.put("task-" + task.id(), new Quick(task.revision(), task.details(), null, null));
            }
        }
        for (var event : queue.meetings(actor, meetings, now)) {
            if (items.stream().anyMatch(i -> i.key().equals("invitation-" + event.getId())
                    && i.title().equals(event.getTitle()) && i.time().equals(event.getStartsAt()))) {
                result.put("invitation-" + event.getId(), new Quick(event.getRevision(), event.getNotes(),
                        ScheduleService.Entry.from(event, null, true).getTimeLabel(), event.getVenue()));
            }
        }
        return result;
    }

    private Snapshot snapshot(OaUserDetails user) {
        if (!user.isEnabled()) throw new AccessDeniedException("账号不可用");
        LocalDateTime now = LocalDateTime.now();
        var counts = queue.counts(user, now);
        var openIds = new ArrayList<Long>();
        long receipt = 0, seal = 0;
        try (var balances = queue.balances(user.getId(), execution.isCustodian(user.getUsername()))) {
            var it = balances.iterator();
            var next = it.hasNext() ? it.next() : null;
            // 按单据依次合并明细，仅保留当前单据的各行数量，复用台账的办理状态判断。
            while (next != null) {
                var balance = next;
                var totals = new HashMap<Integer, Long>();
                do {
                    if (next.lineIndex() != null) totals.put(next.lineIndex(), next.used());
                    next = it.hasNext() ? it.next() : null;
                } while (next != null && next.id().equals(balance.id()));
                var progress = fulfillment.execution(balance.type(), balance.data(), totals);
                if (progress.unknown() || progress.complete()) continue;
                openIds.add(balance.id());
                if (balance.type() == ApplicationType.SEAL) seal++;
                else receipt++;
            }
        }
        long total = counts.approval() + counts.correction() + counts.payment() + receipt + seal + counts.invitation()
                + counts.task() + counts.bulletin();
        var summary = new Summary(total, counts.approval(), counts.correction(), counts.payment(),
                receipt, seal, counts.invitation(), counts.task(), counts.bulletin());
        return new Snapshot(now, summary, openIds);
    }

    private List<Item> items(OaUserDetails user, Snapshot state, Criteria criteria, String kind, int offset, int limit) {
        return queue.rows(user, state.now(), state.openIds(), criteria, kind, offset, limit).stream()
                .map(this::item).toList();
    }

    private Item item(TodoRepository.Entry row) {
        String app = "/applications/" + row.id();
        String details = row.person() + " · " + row.details();
        return switch (row.kind()) {
            case "approval" -> item(row, "待审批", details, "去审批", app + "#decision");
            case "correction" -> item(row, "待补正", row.details(), "补正申请", app + "/revise");
            case "payment" -> item(row, "待登记付款", details, "登记付款",
                    "/payments?keyword=" + URLEncoder.encode(row.details(), StandardCharsets.UTF_8));
            case "receipt" -> item(row, "待收货", row.details(), "登记收货", app + "#execution");
            case "seal" -> item(row, "待用印", details, "登记用印", app + "#execution");
            case "task" -> item(row, "我的任务", row.person() + " 创建 · "
                    + ("DOING".equals(row.details()) ? "进行中" : "待开始"), "处理任务", "/tasks/" + row.id());
            case "bulletin" -> item(row, "待签收", row.person() + " 发布了"
                    + ("POLICY".equals(row.details()) ? "制度" : "公告"), "查看原文", "/bulletins/" + row.id());
            case "invitation" -> item(row, "待回复日程", row.person() + " 邀请你参加" + row.details(),
                    "回复邀请", "/calendar/events/" + row.id() + "#replyForm");
            default -> throw new IllegalStateException("未知待办类型");
        };
    }

    private Item item(TodoRepository.Entry row, String label, String description, String action, String url) {
        return new Item(row.kind(), label, row.title(), description, action, url, row.time(),
                row.urgent() == 1, row.id());
    }
}
