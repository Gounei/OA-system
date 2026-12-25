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
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.Department;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.domain.TaskStatus;
import com.example.flowoa.dto.ChangePasswordForm;
import com.example.flowoa.dto.EmployeeForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalTaskRepository;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;

import jakarta.persistence.criteria.Predicate;

@Service
public class EmployeeService {

    public static final String DEFAULT_PASSWORD = "123456";

    private final EmployeeRepository employeeRepository;
    private final DepartmentRepository departmentRepository;
    private final ApprovalTaskRepository approvalTaskRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public EmployeeService(EmployeeRepository employeeRepository, DepartmentRepository departmentRepository,
                           ApprovalTaskRepository approvalTaskRepository, PasswordEncoder passwordEncoder,
                           AuditService auditService) {
        this.employeeRepository = employeeRepository;
        this.departmentRepository = departmentRepository;
        this.approvalTaskRepository = approvalTaskRepository;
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
        return form;
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.DASHBOARD, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.DEPARTMENTS, allEntries = true),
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

        auditService.record(actor, "新建员工", "员工", employee.getId(),
                "创建员工「" + employee.getFullName() + "」，角色：" + employee.getRole().getLabel());
        return employee.getId();
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.DASHBOARD, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.DEPARTMENTS, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.PENDING_COUNTS, allEntries = true)
    })
    public void update(Long id, EmployeeForm form, Long actorId) {
        Employee actor = getById(actorId);
        Employee target = getById(id);
        ensureCanManage(actor, target, form.getRole());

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
        applyProfile(target, form, email, department);
        if (form.getPassword() != null && !form.getPassword().isBlank()) {
            target.setPasswordHash(passwordEncoder.encode(form.getPassword()));
        }
        employeeRepository.save(target);

        boolean accessChanged = !wasEnabled || !form.isEnabled() || previousRole != form.getRole();
        if (accessChanged) {
            // 被停用或不再担任审批角色的员工，其待办释放回角色池，避免审批卡住。
            approvalTaskRepository.releasePendingTasks(target.getId(), TaskStatus.PENDING);
        }
        auditService.record(actor, "编辑员工", "员工", target.getId(),
                "更新员工「" + target.getFullName() + "」档案，角色：" + target.getRole().getLabel()
                        + "，状态：" + (target.isEnabled() ? "启用" : "停用")
                        + (form.getPassword() != null && !form.getPassword().isBlank() ? "，同时重置密码" : ""));
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.DASHBOARD, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.DEPARTMENTS, allEntries = true),
            @CacheEvict(cacheNames = CacheNames.PENDING_COUNTS, allEntries = true)
    })
    public boolean toggleEnabled(Long id, Long actorId) {
        Employee actor = getById(actorId);
        Employee target = getById(id);
        ensureCanManage(actor, target, target.getRole());
        if (target.getId().equals(actor.getId())) {
            throw new BusinessException("不能停用当前登录账号");
        }
        if (target.isEnabled() && target.getRole() == Role.ADMIN
                && employeeRepository.countByRoleAndEnabledTrue(Role.ADMIN) <= 1) {
            throw new BusinessException("系统至少需要保留一名启用中的系统管理员");
        }
        target.setEnabled(!target.isEnabled());
        employeeRepository.save(target);
        if (!target.isEnabled()) {
            approvalTaskRepository.releasePendingTasks(target.getId(), TaskStatus.PENDING);
        }
        String action = target.isEnabled() ? "启用账号" : "停用账号";
        auditService.record(actor, action, "员工", target.getId(),
                action + "「" + target.getFullName() + "」（" + target.getUsername() + "）");
        return target.isEnabled();
    }

    @Transactional
    public void resetPassword(Long id, Long actorId) {
        Employee actor = getById(actorId);
        Employee target = getById(id);
        ensureCanManage(actor, target, target.getRole());
        target.setPasswordHash(passwordEncoder.encode(DEFAULT_PASSWORD));
        employeeRepository.save(target);
        auditService.record(actor, "重置密码", "员工", target.getId(),
                "重置员工「" + target.getFullName() + "」的登录密码");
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
