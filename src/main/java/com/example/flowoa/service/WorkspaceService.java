package com.example.flowoa.service;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.Department;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.WorkspaceFavorite;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.WorkspaceFavoriteRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.WorkspaceCatalog.Entry;

@Service
@Transactional(readOnly = true)
public class WorkspaceService {
    private static final int MAX_FAVORITES = 8;
    private final WorkspaceCatalog catalog;
    private final WorkspaceFavoriteRepository favorites;
    private final EmployeeRepository employees;
    private final DepartmentRepository departments;

    public WorkspaceService(WorkspaceCatalog catalog, WorkspaceFavoriteRepository favorites,
            EmployeeRepository employees, DepartmentRepository departments) {
        this.catalog = catalog;
        this.favorites = favorites;
        this.employees = employees;
        this.departments = departments;
    }

    public record Desktop(List<Entry> entries, List<Entry> pinned) {
        public List<Entry> shortcuts(Role role) {
            if (!pinned.isEmpty()) return pinned;
            var defaults = switch (role) {
                case FINANCE -> List.of("/payments", "/approvals", "/applications/ledger", "/approvals/history");
                case ADMIN -> List.of("/employees", "/workflow", "/audit", "/calendar/rooms");
                case HR -> List.of("/employees", "/departments", "/applications?scope=all", "/approvals/history");
                case MANAGER -> List.of("/approvals", "/approvals/history", "/copies", "/calendar/new?meeting=true");
                case EMPLOYEE -> List.of("/applications", "/applications/drafts", "/applications/ledger", "/calendar/invitations");
            };
            return defaults.stream().flatMap(path -> entries.stream().filter(e -> e.url().equals(path))).toList();
        }
        public List<String> paths() { return pinned.stream().map(Entry::url).toList(); }
        public Map<String, List<Entry>> groups() {
            return entries.stream().collect(Collectors.groupingBy(Entry::group, LinkedHashMap::new, Collectors.toList()));
        }
    }

    public Desktop desktop(OaUserDetails user) {
        var available = catalog.available(user);
        var byPath = available.stream().collect(Collectors.toMap(Entry::url, Function.identity()));
        var pinned = favorites.findByOwnerIdOrderById(user.getId()).stream()
                .map(f -> byPath.get(f.getPath())).filter(java.util.Objects::nonNull).toList();
        return new Desktop(available, pinned);
    }

    @Transactional
    public void pin(OaUserDetails user, String path, boolean pinned) {
        var owner = employees.findByIdForUpdate(user.getId()).filter(user::matchesSession)
                .orElseThrow(() -> new AccessDeniedException("登录状态已变化"));
        var paths = catalog.available(user).stream().map(Entry::url).collect(Collectors.toSet());
        if (!paths.contains(path)) throw new AccessDeniedException("应用不可用");
        var saved = favorites.findByOwnerIdOrderById(owner.getId());
        var existing = saved.stream().filter(f -> f.getPath().equals(path)).findFirst();
        if (!pinned) {
            existing.ifPresent(favorites::delete);
        } else if (existing.isEmpty()) {
            if (saved.stream().filter(f -> paths.contains(f.getPath())).count() >= MAX_FAVORITES)
                throw new BusinessException("最多可固定 " + MAX_FAVORITES + " 个应用，请先移除一个");
            favorites.deleteAll(saved.stream().filter(f -> !paths.contains(f.getPath())).toList());
            favorites.save(new WorkspaceFavorite(owner, path));
        }
    }

    public record Organization(long active, long total, int departments, List<Department> unassigned) {}

    public Organization organization() {
        var all = departments.findAllByOrderByIdAsc();
        var unassigned = all.stream().filter(d -> !available(d.getManager()) && !available(d.getDelegate())).toList();
        return new Organization(employees.countByEnabledTrue(), employees.count(), all.size(), unassigned);
    }

    private boolean available(Employee e) {
        return e != null && e.isEnabled() && e.getRole() == Role.MANAGER;
    }

    public record RoleOverview(Role role, long members) {}

    public List<RoleOverview> permissions() {
        var counts = employees.activeByRole().stream().collect(Collectors.toMap(
                EmployeeRepository.RoleCount::getRole, EmployeeRepository.RoleCount::getTotal));
        return java.util.Arrays.stream(Role.values())
                .map(role -> new RoleOverview(role, counts.getOrDefault(role, 0L))).toList();
    }
}
