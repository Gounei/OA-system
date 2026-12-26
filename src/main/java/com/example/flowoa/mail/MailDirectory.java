package com.example.flowoa.mail;

import static com.example.flowoa.mail.MailModels.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.mail.MailAccounts.BoundAddress;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

/** 联系人档案中的联系邮箱与可投递的站内邮箱分别维护。所有途径都核对账号、人员编号和启用状态。 */
@Service
public class MailDirectory {
    private final EmployeeRepository employees;
    private final MailAccounts accounts;

    MailDirectory(EmployeeRepository employees, MailAccounts accounts) {
        this.employees = employees;
        this.accounts = accounts;
    }

    public Map<Long, String> available(OaUserDetails viewer, List<Employee> colleagues) {
        try {
            accounts.current(viewer);
            var addresses = new HashMap<Long, String>();
            contacts(colleagues, accounts.directory()).forEach(c -> addresses.put(c.id(), c.email()));
            return addresses;
        } catch (MailException unavailable) {
            // 邮件服务独立启停。未开通邮箱或服务不可用时，通讯录仍能正常工作。
            return Map.of();
        }
    }

    Contact recipient(long id) {
        var employee = employees.findById(id).orElseThrow(MailDirectory::missing);
        return contacts(List.of(employee), accounts.directory()).stream().findFirst().orElseThrow(MailDirectory::missing);
    }

    private static MailException missing() {
        return new MailException(404, "该同事尚未开通邮箱或账号已停用");
    }

    private static List<Contact> contacts(List<Employee> staff, Map<String, BoundAddress> bindings) {
        return staff.stream().filter(Employee::isEnabled).filter(e -> {
            var binding = bindings.get(e.getUsername());
            return binding != null && binding.employeeId() == e.getId();
        }).map(e -> new Contact(e.getId(), e.getFullName(), bindings.get(e.getUsername()).address(),
                e.getDepartment().getName(), e.getPosition())).toList();
    }

    DirectoryPage search(DirectoryQuery query) {
        var term = query.q() == null ? "" : query.q().strip().toLowerCase(Locale.ROOT);
        if (term.length() > 100 || query.page() < 0 || query.page() > 100000) {
            throw new MailException(400, "查询条件无效");
        }
        var bindings = accounts.directory();
        if (bindings.isEmpty()) return new DirectoryPage(List.of(), false);
        var ids = bindings.values().stream().map(BoundAddress::employeeId).toList();
        var matching = bindings.values().stream().filter(b -> b.address().contains(term))
                .map(BoundAddress::employeeId).toList();
        String pattern = "%" + term.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        Specification<Employee> criteria = (root, querySpec, cb) -> {
            var linked = cb.and(cb.isTrue(root.get("enabled")), root.get("id").in(ids));
            if (term.isEmpty()) return linked;
            return cb.and(linked, cb.or(root.get("id").in(matching),
                    cb.like(cb.lower(root.get("fullName")), pattern, '!'),
                    cb.like(cb.lower(root.get("department").get("name")), pattern, '!'),
                    cb.like(cb.lower(root.get("position")), pattern, '!')));
        };
        var page = employees.findAll(criteria, PageRequest.of(query.page(), 20,
                Sort.by("department.name", "fullName", "id")));
        return new DirectoryPage(contacts(page.getContent(), bindings), page.hasNext());
    }

    // 一次处理粘贴的多个姓名或邮箱。重名时不自动选人，避免把信发给同名同事。
    List<Contact> resolve(List<String> terms) {
        if (terms.isEmpty() || terms.size() > 50 || terms.stream().anyMatch(t -> t == null || t.isBlank() || t.length() > 200)) {
            throw new MailException(400, "请核对收件人，最多选择 50 人");
        }
        var bindings = accounts.directory();
        var addresses = terms.stream().map(t -> t.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        var ids = addressIds(bindings, addresses);
        Specification<Employee> criteria = (root, query, cb) -> cb.and(cb.isTrue(root.get("enabled")),
                cb.or(root.get("id").in(ids), root.get("fullName").in(terms)));
        var people = contacts(employees.findAll(criteria), bindings);
        var result = new ArrayList<Contact>();
        for (String term : terms) {
            var matches = people.stream().filter(c -> c.email().equalsIgnoreCase(term) || c.name().equals(term)).toList();
            if (matches.size() != 1) throw new MailException(400, "无法唯一确定收件人，请从通讯录选择同事");
            result.add(matches.getFirst());
        }
        return result;
    }

    // 存稿和发信时重新校验所选账号，不信任前端传回的地址，也不读取整份员工目录。
    List<Contact> forWrite(MailEdits.Input input) {
        var addresses = Stream.of(input.to(), input.cc()).filter(java.util.Objects::nonNull).flatMap(List::stream)
                .filter(java.util.Objects::nonNull).map(t -> t.strip().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        if (addresses.size() > 50) throw new MailException(400, "收件人和抄送人合计不能超过 50 人");
        if (addresses.isEmpty()) return List.of();
        var bindings = accounts.directory();
        var ids = addressIds(bindings, addresses);
        return ids.isEmpty() ? List.of() : contacts(employees.findAllById(ids), bindings);
    }

    private static List<Long> addressIds(Map<String, BoundAddress> bindings, Set<String> addresses) {
        return bindings.values().stream().filter(b -> addresses.contains(b.address())).map(BoundAddress::employeeId).toList();
    }
}
