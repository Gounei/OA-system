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
import com.example.flowoa.dto.EmployeeEdit;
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
    private final ApprovalImpactService impact;
    private final AuditService auditService;
    private final CalendarHandoverService handover;

    public EmployeeService(EmployeeRepository employeeRepository, DepartmentRepository departmentRepository,
                           PasswordEncoder passwordEncoder,
                           AuditService auditService, ApprovalRouting routing, CalendarHandoverService handover,
                           ApprovalImpactService impact) {
        this.impact = impact;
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
                String pattern = "%" + keyword.trim().toLowerCase(Locale.ROOT)
                        .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("fullName")), pattern, '!'),
                        cb.like(cb.lower(root.get("username")), pattern, '!'),
                        cb.like(cb.lower(cb.coalesce(root.get("employeeNo"), "")), pattern, '!'),
                        cb.like(cb.lower(root.get("email")), pattern, '!'),
                        cb.like(cb.lower(cb.coalesce(root.get("phone"), "")), pattern, '!'),
                        cb.like(cb.lower(cb.coalesce(root.get("position"), "")), pattern, '!')));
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
        var request = PageRequest.of(Math.clamp(page, 0, Integer.MAX_VALUE / 10), 10,
                Sort.by(Sort.Direction.DESC, "id"));
        var results = employeeRepository.findAll(specification, request);
        if (results.isEmpty() && request.getPageNumber() > 0) {
            if (results.getTotalPages() == 0) return Page.empty(request.first());
            return employeeRepository.findAll(specification, request.withPage(results.getTotalPages() - 1));
        }
        return results;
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

    @Transactional(readOnly = true)
    public ApprovalImpactService.Impact approvalPreview(Long id, Long actorId) {
        var target = getById(id);
        ensureCanManage(getById(actorId), target, target.getRole());
        return impact.remove(target);
    }

    private void checkRevision(Employee target, Long revision) {
        if (revision == null || revision != target.getRevision()) {
            throw new BusinessException("员工档案或账号状态已变更，本次修改未保存。请核对最新信息后重试");
        }
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.DASHBOARD, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.DEPARTMENTS, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.UNREAD_COUNTS, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.PENDING_COUNTS, allEntries = true)
    })
    public Long create(EmployeeForm form, Long actorId) {
        Employee actor = employeeRepository.findByIdForUpdate(actorId)
                .orElseThrow(() -> new BusinessException("当前账号不可用"));
        ensureCanManage(actor, null, form.getRole());

        String username = form.getUsername().trim().toLowerCase(Locale.ROOT);
        String email = form.getEmail().trim().toLowerCase(Locale.ROOT);
        if (employeeRepository.existsByUsername(username)) {
            throw new BusinessException("登录账号已存在，请更换账号");
        }
        if (employeeRepository.existsByEmail(email)) {
            throw new BusinessException("邮箱已被其他员工使用");
        }
        validatePassword(form);
        Department department = requireDepartment(form.getDepartmentId());

        Employee employee = new Employee();
        employee.setUsername(username);
        employee.setPasswordHash(passwordEncoder.encode(form.getPassword()));
        employee.setEnabled(form.isEnabled());
        applyProfile(employee, form.getFullName(), email, form.getPhone());
        employee.setDepartment(department);
        employee.setPosition(form.getPosition().trim());
        employee.setRole(form.getRole());
        employeeRepository.saveAndFlush(employee);
        employee.setEmployeeNo(String.format("EMP%04d", employee.getId()));
        employeeRepository.save(employee);

        routing.onAccessGranted(employee);
        auditService.record(actor, "新建员工", "员工", employee.getId(),
                "创建员工「" + employee.getFullName() + "」，角色：" + employee.getRole().getLabel());
        return employee.getId();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(cacheNames = {CacheNames.DASHBOARD, CacheNames.DEPARTMENTS}, allEntries = true)
    public void updateProfile(Long id, EmployeeEdit.Profile form, Long actorId) {
        var accounts = lockAccounts(id, actorId, null, null);
        var target = accounts.target();
        ensureCanManage(accounts.actor(), target, target.getRole());
        checkRevision(target, form.revision());
        String email = form.email().trim().toLowerCase(Locale.ROOT);
        if (employeeRepository.existsByEmailAndIdNot(email, id)) {
            throw new BusinessException("邮箱已被其他员工使用");
        }
        String oldName = target.getFullName();
        applyProfile(target, form.fullName(), email, form.phone());
        auditService.record(accounts.actor(), "编辑员工", "员工", id,
                "更新员工「" + oldName + "」基本资料" + (oldName.equals(target.getFullName())
                        ? "" : "，更名为「" + target.getFullName() + "」"));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(cacheNames = {CacheNames.DASHBOARD, CacheNames.DEPARTMENTS, CacheNames.UNREAD_COUNTS,
            CacheNames.PENDING_COUNTS}, allEntries = true)
    public void updateAssignment(Long id, EmployeeEdit.Assignment form, Long actorId) {
        // 与负责人调整、停用使用相同的锁顺序，避免两次并发调岗分别看到另一人仍可审批。
        departmentRepository.lockHierarchy();
        var accounts = lockAccounts(id, actorId, null, null);
        var target = accounts.target();
        ensureCanManage(accounts.actor(), target, form.role());
        checkRevision(target, form.revision());
        Role previous = target.getRole();
        boolean changed = previous != form.role();
        if (changed && id.equals(actorId)) throw new BusinessException("不能修改自己的角色");
        if (changed && target.isEnabled()) {
            checkAdminCoverage(target);
            impact.remove(target).requireCoverage();
        }
        Department department = requireDepartment(form.departmentId());
        String before = assignmentLabel(target);
        target.setDepartment(department);
        target.setPosition(form.position().trim());
        target.setRole(form.role());
        if (changed && target.isEnabled()) {
            routing.onAccessRemoved(target, previous);
            routing.onAccessGranted(target);
        }
        auditService.record(accounts.actor(), "编辑员工", "员工", id,
                "员工「" + target.getFullName() + "」任职由「" + before + "」调整为「" + assignmentLabel(target) + "」");
    }

    private String assignmentLabel(Employee employee) {
        return employee.getDepartment().getName() + " / " + employee.getPosition() + " / " + employee.getRole().getLabel();
    }

    private void checkAdminCoverage(Employee target) {
        if (target.getRole() == Role.ADMIN && employeeRepository.countByRoleAndEnabledTrue(Role.ADMIN) <= 1) {
            throw new BusinessException("系统至少需要保留一名启用中的系统管理员");
        }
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
        return toggleEnabled(id, actorId, expectedEnabled, calendarAction, successorId, getById(id).getRevision());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(cacheNames = {CacheNames.DASHBOARD, CacheNames.DEPARTMENTS, CacheNames.UNREAD_COUNTS,
            CacheNames.PENDING_COUNTS}, allEntries = true)
    public boolean toggleEnabled(Long id, Long actorId, Boolean expectedEnabled, String calendarAction,
                                 Long successorId, Long revision) {
        departmentRepository.lockHierarchy();
        var accounts = lockAccounts(id, actorId, calendarAction, successorId);
        Employee actor = accounts.actor();
        Employee target = accounts.target();
        ensureCanManage(actor, target, target.getRole());
        checkRevision(target, revision);
        if (expectedEnabled != null && expectedEnabled != target.isEnabled()) {
            throw new BusinessException("账号状态已变更，请刷新员工列表");
        }
        if (target.getId().equals(actor.getId())) {
            throw new BusinessException("不能停用当前登录账号");
        }
        if (target.isEnabled()) {
            checkAdminCoverage(target);
            impact.remove(target).requireCoverage();
            handover.onDisable(target, actor, calendarAction, accounts.successor());
        }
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
        return resetPassword(id, actorId, getById(id).getRevision());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public String resetPassword(Long id, Long actorId, Long revision) {
        var accounts = lockAccounts(id, actorId, null, null);
        Employee actor = accounts.actor();
        Employee target = accounts.target();
        ensureCanManage(actor, target, target.getRole());
        checkRevision(target, revision);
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
        Employee employee = employeeRepository.findByIdForUpdate(employeeId)
                .filter(Employee::isEnabled).orElseThrow(() -> new BusinessException("当前账号不可用"));
        if (!passwordEncoder.matches(form.getCurrentPassword(), employee.getPasswordHash())) {
            throw new BusinessException("原密码不正确");
        }
        if (!form.getNewPassword().equals(form.getConfirmPassword())) {
            throw new BusinessException("两次输入的新密码不一致");
        }
        if (form.getNewPassword().length() < 6 || form.getNewPassword().length() > 64) {
            throw new BusinessException("新密码长度需在 6-64 位之间");
        }
        if (passwordEncoder.matches(form.getNewPassword(), employee.getPasswordHash())) {
            throw new BusinessException("新密码不能与原密码相同");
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
        if (!actor.isEnabled() || !actor.getRole().isOrganizationManager()) {
            throw new BusinessException("当前账号没有员工管理权限");
        }
        if (actor.getRole() == Role.HR) {
            if (requestedRole == Role.ADMIN || (target != null && target.getRole() == Role.ADMIN)) {
                throw new BusinessException("人事专员不能创建或修改系统管理员账号");
            }
        }
    }

    private void validatePassword(EmployeeForm form) {
        String password = form.getPassword();
        if (password == null || password.isBlank()) {
            throw new BusinessException("请设置初始登录密码");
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

    private void applyProfile(Employee employee, String fullName, String email, String phone) {
        employee.setFullName(fullName.trim());
        employee.setEmail(email);
        employee.setPhone(phone == null || phone.isBlank() ? null : phone.trim());
    }
}
