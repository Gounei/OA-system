package com.example.flowoa.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.ResponseEntity;

import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;

/** 站内选人只返回展示字段。邀请和抄送在提交事务中分别复核成员资格。 */
@RestController
public class PeopleController {
    private final EmployeeRepository people;

    public PeopleController(EmployeeRepository people) { this.people = people; }

    public record Person(Long id, String name, String code, String unit, String job) {}
    public record Result(Long actor, List<Person> items, boolean more) {}

    @GetMapping("/api/people")
    public ResponseEntity<Result> search(@AuthenticationPrincipal OaUserDetails user,
                         @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int page,
                         @RequestParam(required = false) Long dept, @RequestParam(required = false) List<Long> exclude,
                         @RequestParam(required = false) List<Long> include) {
        if (q.length() > 120 || page < 0 || page > 100000 || (exclude != null && exclude.size() > 250)
                || (include != null && (include.isEmpty() || include.size() > 50 || dept != null))) {
            return ResponseEntity.badRequest().build();
        }
        var omit = new ArrayList<Long>();
        omit.add(user.getId());
        if (exclude != null) omit.addAll(exclude);
        var term = "%" + q.strip().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        var rows = include == null ? people.candidates(dept, term, omit, PageRequest.of(page, 25))
                : people.selectedCandidates(include, term, omit, PageRequest.of(page, 50));
        var items = rows.stream().map(e -> new Person(e.getId(), e.getFullName(), e.getEmployeeNo(),
                e.getDepartment().getName(), e.getPosition())).toList();
        return ResponseEntity.ok(new Result(user.getId(), items, rows.hasNext()));
    }
}
