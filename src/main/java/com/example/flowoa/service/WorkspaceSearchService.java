package com.example.flowoa.service;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.WorkspaceSearchRepository;
import com.example.flowoa.security.OaUserDetails;

@Service
@Transactional(readOnly = true)
public class WorkspaceSearchService {
    public enum Scope {
        ALL("全部"), APPLICATIONS("申请"), PEOPLE("同事"), EVENTS("日程与会议"), TASKS("任务"), BULLETINS("公告与制度"), APPS("应用");

        private final String label;

        Scope(String label) { this.label = label; }

        public String getLabel() { return label; }
        public String getKey() { return name().toLowerCase(Locale.ROOT); }

        static Scope parse(String key) {
            return Arrays.stream(values()).filter(s -> s.getKey().equals(key)).findFirst().orElse(ALL);
        }
    }

    public record Row(String title, String description, String url, String action, String icon) {}
    public record Section(Scope scope, Page<Row> items) {}
    public record Results(String query, Scope scope, List<Section> sections) {
        public long total() { return sections.stream().mapToLong(s -> s.items().getTotalElements()).sum(); }
    }

    private static final int PREVIEW = 4;
    private static final int PAGE_SIZE = 12;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final EmployeeRepository employees;
    private final WorkspaceSearchRepository repository;
    private final ExecutionService execution;
    private final WorkspaceCatalog catalog;

    public WorkspaceSearchService(EmployeeRepository employees, WorkspaceSearchRepository repository,
                                  ExecutionService execution, WorkspaceCatalog catalog) {
        this.employees = employees;
        this.repository = repository;
        this.execution = execution;
        this.catalog = catalog;
    }

    public Results search(OaUserDetails user, String input, String type, int page) {
        var actor = employees.findById(user.getId()).filter(user::matchesSession)
                .map(OaUserDetails::new).orElseThrow(() -> new AccessDeniedException("登录信息已过期"));
        var scope = Scope.parse(type);
        String query = input == null ? "" : input.strip();
        if (query.isBlank()) return new Results("", scope, List.of());
        if (query.codePointCount(0, query.length()) > 80) query = query.substring(0, query.offsetByCodePoints(0, 80));

        var sections = new ArrayList<Section>();
        String keyword = query.toLowerCase(Locale.ROOT);
        String term = "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        int number = page < 0 || page >= Integer.MAX_VALUE / PAGE_SIZE ? 0 : page;
        var request = scope == Scope.ALL ? PageRequest.of(0, PREVIEW) : PageRequest.of(number, PAGE_SIZE);
        for (var category : Scope.values()) {
            if (category == Scope.ALL || (scope != Scope.ALL && scope != category)) continue;
            var rows = find(category, actor, term, keyword, request);
            if (rows.isEmpty() && rows.getTotalElements() > 0) {
                rows = find(category, actor, term, keyword, request.first());
            }
            if (rows.hasContent()) sections.add(new Section(category, rows));
        }
        return new Results(query, scope, List.copyOf(sections));
    }

    private Page<Row> find(Scope scope, OaUserDetails actor, String term, String keyword, Pageable page) {
        Long id = actor.getId();
        Role role = actor.getRole();
        return switch (scope) {
            case APPLICATIONS -> repository.applications(term, id, role, TaskStatus.PENDING,
                    role.isCompanyApplications(), execution.isCustodian(actor.getUsername()), page)
                    .map(a -> new Row(a.getTitle(), join(a.getApplicationType().getLabel(), a.getApplicantName(),
                            a.getApplicationNo()), "/applications/" + a.getId(), a.getApplicationStatus().getLabel(), null));
            case PEOPLE -> repository.people(term, page).map(p -> {
                boolean self = id.equals(p.getId());
                return new Row(p.getFullName(), join(p.getDepartmentName(), p.getPosition(), p.getEmail()),
                        self ? "/profile" : "/chat/" + p.getId(), self ? "个人资料" : "发消息", null);
            });
            case EVENTS -> repository.events(term, id, page).map(e -> new Row(e.getTitle(),
                    join(e.getAllDay() ? e.getStartsAt().toLocalDate() + " 全天" : TIME.format(e.getStartsAt()),
                            e.getVenue()), "/calendar/events/" + e.getId(), e.getMeeting() ? "会议" : "日程", null));
            case TASKS -> repository.tasks(term, id, page).map(w -> new Row(w.getTitle(),
                    join(w.getPerson() + " 负责", TIME.format(w.getTime()) + " 截止"), "/tasks/" + w.getId(),
                    com.example.flowoa.domain.WorkTask.label(w.getCategory()), null));
            case BULLETINS -> repository.bulletins(term, id, page).map(b -> new Row(b.getTitle(),
                    join(b.getPerson(), TIME.format(b.getTime())), "/bulletins/" + b.getId(),
                    "POLICY".equals(b.getCategory()) ? "制度" : "公告", null));
            case APPS -> apps(actor, keyword, page);
            case ALL -> throw new IllegalArgumentException("请选择具体分类");
        };
    }

    private Page<Row> apps(OaUserDetails actor, String keyword, Pageable page) {
        var rows = catalog.available(actor).stream()
                .filter(e -> join(e.title(), e.subtitle(), e.group()).toLowerCase(Locale.ROOT).contains(keyword))
                .map(e -> new Row(e.title(), e.subtitle(), e.url(), e.group(), e.icon()))
                .toList();
        int start = (int) Math.min(page.getOffset(), rows.size());
        return new PageImpl<>(rows.subList(start, Math.min(start + page.getPageSize(), rows.size())), page, rows.size());
    }

    private static String join(String... parts) {
        return Stream.of(parts).filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(" · "));
    }
}
