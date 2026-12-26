package com.example.flowoa.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.Department;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.ChangePasswordForm;
import com.example.flowoa.dto.EmployeeForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;

import jakarta.persistence.criteria.Predicate;

@Service
public class EmployeeService {

    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    private final EmployeeRepository employeeRepository;
    private final DepartmentRepository departmentRepository;
    private final PasswordEncoder passwordEncoder;
    private final ApprovalRouting routing;
    private final AuditService auditService;
    private final CalendarHandoverService handover;

    public EmployeeService(EmployeeRepository employeeRepository, DepartmentRepository departmentRepository,
                           PasswordEncoder passwordEncoder,
                           AuditService auditService, ApprovalRouting routing, CalendarHandoverService handover) {
        this.handover = handover;
        this.routing = routing;
        this.employeeRepository = employeeRepository;
        this.departmentRepository = departmentRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public Page<Employee> search(String keyword, Role role, Long departmentId, Boolean enabled, int page) {
        Specification<Employee> specification = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (keyword != null && !keyword.isBlank()) {
                String pattern = "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("fullName")), pattern),
                        cb.like(cb.lower(root.get("username")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.get("employeeNo"), "")), pattern),
                        cb.like(cb.lower(root.get("email")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.get("phone"), "")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.get("position"), "")), pattern)));
            }
            if (role != null) {
                predicates.add(cb.equal(root.get("role"), role));
            }
            if (departmentId != null) {
                predicates.add(cb.equal(root.get("department").get("id"), departmentId));
            }
            if (enabled != null) {
                predicates.add(cb.equal(root.get("enabled"), enabled));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        return employeeRepository.findAll(specification,
                PageRequest.of(Math.max(page, 0), 10, Sort.by(Sort.Direction.DESC, "id")));
    }

    @Transactional(readOnly = true)
    public Employee getById(Long id) {
        return employeeRepository.findById(id)
                .orElseThrow(() -> new BusinessException("员工不存在或已被删除"));
    }

    @Transactional(readOnly = true)
    public Employee getByUsername(String username) {
        return employeeRepository.findByUsername(username)
                .orElseThrow(() -> new BusinessException("账号不存在"));
    }

    @Transactional(readOnly = true)
    public CalendarHandoverService.Preview handoverPreview(Long id, Long actorId) {
        Employee actor = getById(actorId);
        Employee target = getById(id);
        ensureCanManage(actor, target, target.getRole());
        if (!actor.isEnabled() || id.equals(actorId)) throw new BusinessException("不能停用当前登录账号");
        return target.isEnabled() ? handover.preview(id, actorId) : null;
    }

    private record Accounts(Employee actor, Employee target, Employee successor) {}

    private Accounts lockAccounts(Long id, Long actorId, String action, Long successorId) {
        var ids = new ArrayList<>(List.of(id, actorId));
        if ("transfer".equals(action) && successorId != null) ids.add(successorId);
        var locked = employeeRepository.lockParticipants(ids).stream()
                .collect(java.util.stream.Collectors.toMap(Employee::getId, e -> e));
        var actor = locked.get(actorId);
        var target = locked.get(id);
        if (actor == null || !actor.isEnabled()) throw new BusinessException("当前账号已停用");
        if (target == null) throw new BusinessException("员工不存在或已被删除");
        return new Accounts(actor, target, successorId == null ? null : locked.get(successorId));
    }

    public EmployeeForm toForm(Employee employee) {
        EmployeeForm form = new EmployeeForm();
        form.setUsername(employee.getUsername());
        form.setFullName(employee.getFullName());
        form.setEmail(employee.getEmail());
        form.setPhone(employee.getPhone());
        form.setPosition(employee.getPosition());
        form.setRole(employee.getRole());
        form.setDepartmentId(employee.getDepartment() == null ? null : employee.getDepartment().getId());
        form.setEnabled(employee.isEnabled());
        form.setExpectedEnabled(employee.isEnabled());
        return form;
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.DASHBOARD, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.DEPARTMENTS, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.PENDING_COUNTS, allEntries = true)
    })
    public Long create(EmployeeForm form, Long actorId) {
        Employee actor = getById(actorId);
        ensureCanManage(actor, null, form.getRole());

        String username = form.getUsername().trim().toLowerCase(Locale.ROOT);
        String email = form.getEmail().trim().toLowerCase(Locale.ROOT);
        if (employeeRepository.existsByUsername(username)) {
            throw new BusinessException("登录账号已存在，请更换账号");
        }
        if (employeeRepository.existsByEmail(email)) {
            throw new BusinessException("邮箱已被其他员工使用");
        }
        validatePassword(form, true);
        Department department = requireDepartment(form.getDepartmentId());

        Employee employee = new Employee();
        employee.setUsername(username);
        employee.setPasswordHash(passwordEncoder.encode(form.getPassword()));
        employee.setEnabled(form.isEnabled());
        applyProfile(employee, form, email, department);
        employeeRepository.saveAndFlush(employee);
        employee.setEmployeeNo(String.format("EMP%04d", employee.getId()));
        employeeRepository.save(employee);

        routing.onAccessGranted(employee);
        auditService.record(actor, "新建员工", "员工", employee.getId(),
                "创建员工「" + employee.getFullName() + "」，角色：" + employee.getRole().getLabel());
        return employee.getId();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(cacheNames = {CacheNames.DASHBOARD, CacheNames.DEPARTMENTS, CacheNames.UNREAD_COUNTS,
            CacheNames.PENDING_COUNTS}, allEntries = true)
    public void update(Long id, EmployeeForm form, Long actorId) {
        var accounts = lockAccounts(id, actorId, form.getCalendarAction(), form.getSuccessorId());
        Employee actor = accounts.actor();
        Employee target = accounts.target();
        ensureCanManage(actor, target, form.getRole());
        Boolean expected = form.getExpectedEnabled();
        if ((expected != null && expected != target.isEnabled())
                || (expected == null && !target.isEnabled() && form.isEnabled())) {
            throw new BusinessException("账号状态已变更，请重新打开员工档案再操作");
        }

        if (target.getId().equals(actor.getId())
                && (target.getRole() != form.getRole() || !form.isEnabled())) {
            throw new BusinessException("不能停用当前登录账号或修改自己的角色");
        }
        if (target.getRole() == Role.ADMIN && target.isEnabled()
                && (form.getRole() != Role.ADMIN || !form.isEnabled())
                && employeeRepository.countByRoleAndEnabledTrue(Role.ADMIN) <= 1) {
            throw new BusinessException("系统至少需要保留一名启用中的系统管理员");
        }

        String email = form.getEmail().trim().toLowerCase(Locale.ROOT);
        if (employeeRepository.existsByEmailAndIdNot(email, id)) {
            throw new BusinessException("邮箱已被其他员工使用");
        }
        validatePassword(form, false);
        Department department = requireDepartment(form.getDepartmentId());

        Role previousRole = target.getRole();
        boolean wasEnabled = target.isEnabled();
        if (wasEnabled && !form.isEnabled()) {
            handover.onDisable(target, actor, form.getCalendarAction(), accounts.successor());
        }
        applyProfile(target, form, email, department);
        if (form.getPassword() != null && !form.getPassword().isBlank()) {
            if (id.equals(actorId)) throw new BusinessException("请在个人中心修改自己的密码");
            target.setPasswordHash(passwordEncoder.encode(form.getPassword()));
            target.setPasswordChangeRequired(true);
        }
        employeeRepository.save(target);

        if (wasEnabled && (!form.isEnabled() || previousRole != form.getRole())) {
            routing.onAccessRemoved(target, previousRole);
        }
        if (form.isEnabled() && (!wasEnabled || previousRole != form.getRole())) {
            routing.onAccessGranted(target);
        }
        auditService.record(actor, "编辑员工", "员工", target.getId(),
                "更新员工「" + target.getFullName() + "」档案，角色：" + target.getRole().getLabel()
                        + "，状态：" + (target.isEnabled() ? "启用" : "停用")
                        + (form.getPassword() != null && !form.getPassword().isBlank() ? "，同时重置密码" : ""));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(cacheNames = {CacheNames.DASHBOARD, CacheNames.DEPARTMENTS, CacheNames.UNREAD_COUNTS,
            CacheNames.PENDING_COUNTS}, allEntries = true)
    public boolean toggleEnabled(Long id, Long actorId) {
        return toggleEnabled(id, actorId, null, null, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(cacheNames = {CacheNames.DASHBOARD, CacheNames.DEPARTMENTS, CacheNames.UNREAD_COUNTS,
            CacheNames.PENDING_COUNTS}, allEntries = true)
    public boolean toggleEnabled(Long id, Long actorId, Boolean expectedEnabled, String calendarAction, Long successorId) {
        var accounts = lockAccounts(id, actorId, calendarAction, successorId);
        Employee actor = accounts.actor();
        Employee target = accounts.target();
        ensureCanManage(actor, target, target.getRole());
        if (expectedEnabled != null && expectedEnabled != target.isEnabled()) {
            throw new BusinessException("账号状态已变更，请刷新员工列表");
        }
        if (target.getId().equals(actor.getId())) {
            throw new BusinessException("不能停用当前登录账号");
        }
        if (target.isEnabled() && target.getRole() == Role.ADMIN
                && employeeRepository.countByRoleAndEnabledTrue(Role.ADMIN) <= 1) {
            throw new BusinessException("系统至少需要保留一名启用中的系统管理员");
        }
        if (target.isEnabled()) handover.onDisable(target, actor, calendarAction, accounts.successor());
        target.setEnabled(!target.isEnabled());
        employeeRepository.save(target);
        if (!target.isEnabled()) {
            routing.onAccessRemoved(target, target.getRole());
        } else {
            routing.onAccessGranted(target);
        }
        String action = target.isEnabled() ? "启用账号" : "停用账号";
        auditService.record(actor, action, "员工", target.getId(),
                action + "「" + target.getFullName() + "」（" + target.getUsername() + "）");
        return target.isEnabled();
    }

    @Transactional
    public String resetPassword(Long id, Long actorId) {
        Employee actor = getById(actorId);
        Employee target = getById(id);
        ensureCanManage(actor, target, target.getRole());
        if (id.equals(actorId)) throw new BusinessException("请在个人中心修改自己的密码");
        byte[] bytes = new byte[15];
        RANDOM.nextBytes(bytes);
        String temporary = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        target.setPasswordHash(passwordEncoder.encode(temporary));
        target.setPasswordChangeRequired(true);
        employeeRepository.save(target);
        auditService.record(actor, "重置密码", "员工", target.getId(),
                "重置员工「" + target.getFullName() + "」的登录密码");
        return temporary;
    }

    @Transactional
    public void changePassword(Long employeeId, ChangePasswordForm form) {
        Employee employee = getById(employeeId);
        if (!passwordEncoder.matches(form.getCurrentPassword(), employee.getPasswordHash())) {
            throw new BusinessException("当前密码不正确");
        }
        if (!form.getNewPassword().equals(form.getConfirmPassword())) {
            throw new BusinessException("两次输入的新密码不一致");
        }
        if (form.getNewPassword().length() < 6 || form.getNewPassword().length() > 64) {
            throw new BusinessException("新密码长度需在 6-64 位之间");
        }
        if (passwordEncoder.matches(form.getNewPassword(), employee.getPasswordHash())) {
            throw new BusinessException("新密码不能与当前密码相同");
        }
        employee.setPasswordHash(passwordEncoder.encode(form.getNewPassword()));
        employee.setPasswordChangeRequired(false);
        employeeRepository.save(employee);
        auditService.record(employee, "修改密码", "员工", employee.getId(), "员工修改了本人登录密码");
    }

    public List<Role> assignableRoles(Employee actor) {
        List<Role> roles = new ArrayList<>();
        for (Role role : Role.values()) {
            if (role == Role.ADMIN && actor.getRole() != Role.ADMIN) {
                continue;
            }
            roles.add(role);
        }
        return roles;
    }

    private void ensureCanManage(Employee actor, Employee target, Role requestedRole) {
        if (actor.getRole() != Role.ADMIN && actor.getRole() != Role.HR) {
            throw new BusinessException("当前账号没有员工管理权限");
        }
        if (actor.getRole() == Role.HR) {
            if (requestedRole == Role.ADMIN || (target != null && target.getRole() == Role.ADMIN)) {
                throw new BusinessException("人事专员不能创建或修改系统管理员账号");
            }
        }
    }

    private void validatePassword(EmployeeForm form, boolean required) {
        String password = form.getPassword();
        if (password == null || password.isBlank()) {
            if (required) {
                throw new BusinessException("请设置初始登录密码");
            }
            if (form.getConfirmPassword() != null && !form.getConfirmPassword().isBlank()) {
                throw new BusinessException("两次输入的密码不一致");
            }
            return;
        }
        if (password.length() < 6 || password.length() > 64) {
            throw new BusinessException("密码长度需在 6-64 位之间");
        }
        if (!password.equals(form.getConfirmPassword())) {
            throw new BusinessException("两次输入的密码不一致");
        }
    }

    private Department requireDepartment(Long departmentId) {
        if (departmentId == null) {
            throw new BusinessException("请选择所属部门");
        }
        return departmentRepository.findById(departmentId)
                .orElseThrow(() -> new BusinessException("所选部门不存在"));
    }

    private void applyProfile(Employee employee, EmployeeForm form, String email, Department department) {
        employee.setFullName(form.getFullName().trim());
        employee.setEmail(email);
        String phone = form.getPhone() == null ? null : form.getPhone().trim();
        employee.setPhone(phone == null || phone.isEmpty() ? null : phone);
        employee.setPosition(form.getPosition().trim());
        employee.setRole(form.getRole());
        employee.setDepartment(department);
        employee.setEnabled(form.isEnabled());
    }
}
