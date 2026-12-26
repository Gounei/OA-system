package com.example.flowoa.service;

import java.util.ArrayList;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.List;
import java.util.Locale;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.Department;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.DepartmentForm;
import com.example.flowoa.dto.DepartmentOption;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.DepartmentRepository;
import com.example.flowoa.repository.EmployeeRepository;

@Service
public class DepartmentService {

    private final DepartmentRepository departmentRepository;
    private final EmployeeRepository employeeRepository;
    private final ApprovalRouting routing;
    private final AuditService auditService;

    public DepartmentService(DepartmentRepository departmentRepository, EmployeeRepository employeeRepository,
                             AuditService auditService, ApprovalRouting routing) {
        this.routing = routing;
        this.departmentRepository = departmentRepository;
        this.employeeRepository = employeeRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<Department> findAll() {
        return departmentRepository.findAllByOrderByIdAsc();
    }

    @Transactional(readOnly = true)
    public Department getById(Long id) {
        return departmentRepository.findById(id)
                .orElseThrow(() -> new BusinessException("部门不存在或已被删除"));
    }

    @Transactional(readOnly = true)
    public Map<Long, Long> employeeCounts() {
        return employeeRepository.countsByDepartment().stream().collect(Collectors.toMap(
                EmployeeRepository.DepartmentCount::getDepartmentId, EmployeeRepository.DepartmentCount::getTotal));
    }

    @Transactional(readOnly = true)
    public List<Employee> findAvailableManagers() {
        return employeeRepository.findByRoleAndEnabledTrueOrderByFullNameAsc(Role.MANAGER);
    }

    @Cacheable(cacheNames = CacheNames.DEPARTMENTS, key = "'options'")
    @Transactional(readOnly = true)
    public List<DepartmentOption> options() {
        List<DepartmentOption> options = new ArrayList<>();
        for (Department department : departmentRepository.findAllByOrderByIdAsc()) {
            options.add(new DepartmentOption(
                    department.getId(),
                    department.getCode(),
                    department.getName(),
                    department.getManager() == null ? null : department.getManager().getFullName()));
        }
        return options;
    }

    public DepartmentForm toForm(Department department) {
        DepartmentForm form = new DepartmentForm();
        form.setCode(department.getCode());
        form.setName(department.getName());
        form.setDescription(department.getDescription());
        form.setDelegateId(department.getDelegate() == null ? null : department.getDelegate().getId());
        form.setManagerId(department.getManager() == null ? null : department.getManager().getId());
        return form;
    }

    @Transactional
    @CacheEvict(cacheNames = { CacheNames.DEPARTMENTS, CacheNames.DASHBOARD }, allEntries = true)
    public Long create(DepartmentForm form, Long actorId) {
        String code = form.getCode().trim().toUpperCase(Locale.ROOT);
        String name = form.getName().trim();
        if (departmentRepository.findByCode(code).isPresent()) {
            throw new BusinessException("部门编码已存在，请更换编码");
        }
        if (departmentRepository.findByName(name).isPresent()) {
            throw new BusinessException("部门名称已存在，请更换名称");
        }
        Department department = new Department();
        apply(department, form, code, name);
        departmentRepository.save(department);
        Employee actor = employeeRepository.getReferenceById(actorId);
        auditService.record(actor, "新建部门", "部门", department.getId(), "创建部门「" + department.getName() + "」");
        return department.getId();
    }

    @Transactional
    @CacheEvict(cacheNames = { CacheNames.DEPARTMENTS, CacheNames.DASHBOARD,
            CacheNames.PENDING_COUNTS, CacheNames.UNREAD_COUNTS }, allEntries = true)
    public void update(Long id, DepartmentForm form, Long actorId) {
        Department department = getById(id);
        String code = form.getCode().trim().toUpperCase(Locale.ROOT);
        String name = form.getName().trim();
        if (departmentRepository.existsByCodeAndIdNot(code, id)) {
            throw new BusinessException("部门编码已被其他部门使用");
        }
        if (departmentRepository.existsByNameAndIdNot(name, id)) {
            throw new BusinessException("部门名称已被其他部门使用");
        }
        apply(department, form, code, name);
        departmentRepository.save(department);
        Employee actor = employeeRepository.getReferenceById(actorId);
        routing.onDepartmentChange(id);
        auditService.record(actor, "编辑部门", "部门", department.getId(), "更新部门「" + department.getName() + "」");
    }

    @Transactional
    @CacheEvict(cacheNames = { CacheNames.DEPARTMENTS, CacheNames.DASHBOARD }, allEntries = true)
    public void delete(Long id, Long actorId) {
        Department department = getById(id);
        routing.checkDepartmentRemoval(id);
        if (employeeRepository.countByDepartmentId(id) > 0) {
            throw new BusinessException("该部门下仍有员工，请先调整员工所属部门");
        }
        String name = department.getName();
        departmentRepository.delete(department);
        Employee actor = employeeRepository.getReferenceById(actorId);
        auditService.record(actor, "删除部门", "部门", id, "删除部门「" + name + "」");
    }

    private void apply(Department department, DepartmentForm form, String code, String name) {
        department.setCode(code);
        department.setName(name);
        String description = form.getDescription() == null ? null : form.getDescription().trim();
        department.setDescription(description == null || description.isEmpty() ? null : description);
        if (form.getManagerId() != null && form.getManagerId().equals(form.getDelegateId())) {
            throw new BusinessException("部门负责人与代理经理不能为同一人");
        }
        department.setManager(requireManager(form.getManagerId()));
        department.setDelegate(requireManager(form.getDelegateId()));
    }

    private Employee requireManager(Long id) {
        if (id == null) return null;
        Employee manager = employeeRepository.findById(id)
                .orElseThrow(() -> new BusinessException("所选部门负责人不存在"));
        if (!manager.isEnabled() || manager.getRole() != Role.MANAGER) {
            throw new BusinessException("部门负责人必须为启用中的部门经理账号");
        }
        return manager;
    }
}
