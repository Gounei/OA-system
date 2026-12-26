package com.example.flowoa.web;

import java.util.Arrays;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.EmployeeForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.DepartmentService;
import com.example.flowoa.service.EmployeeService;

import jakarta.validation.Valid;

@Controller
@RequestMapping("/employees")
@PreAuthorize("hasAnyRole('ADMIN','HR')")
public class EmployeeController {

    private final EmployeeService employeeService;
    private final DepartmentService departmentService;

    public EmployeeController(EmployeeService employeeService, DepartmentService departmentService) {
        this.employeeService = employeeService;
        this.departmentService = departmentService;
    }

    @GetMapping
    public String list(@RequestParam(required = false) String keyword,
                       @RequestParam(required = false) Role role,
                       @RequestParam(required = false) Long departmentId,
                       @RequestParam(required = false) Boolean enabled,
                       @RequestParam(defaultValue = "0") int page, Model model) {
        Page<Employee> employees = employeeService.search(keyword, role, departmentId, enabled, page);
        model.addAttribute("employees", employees);
        model.addAttribute("pageNumbers", PageSupport.numbers(employees));
        model.addAttribute("departments", departmentService.options());
        model.addAttribute("roles", Role.values());
        model.addAttribute("keyword", keyword == null ? "" : keyword);
        model.addAttribute("selectedRole", role);
        model.addAttribute("selectedDepartmentId", departmentId);
        model.addAttribute("selectedEnabled", enabled);
        return "employees/list";
    }

    @GetMapping("/new")
    public String createForm(@AuthenticationPrincipal OaUserDetails user, Model model) {
        EmployeeForm form = new EmployeeForm();
        form.setRole(Role.EMPLOYEE);
        form.setEnabled(true);
        model.addAttribute("form", form);
        prepareForm(model, user, null);
        return "employees/form";
    }

    @PostMapping("/new")
    public String create(@AuthenticationPrincipal OaUserDetails user,
                         @Valid @ModelAttribute("form") EmployeeForm form, BindingResult bindingResult,
                         Model model, RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            prepareForm(model, user, null);
            return "employees/form";
        }
        try {
            employeeService.create(form, user.getId());
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
            prepareForm(model, user, null);
            return "employees/form";
        }
        redirectAttributes.addFlashAttribute("success", "员工账号已创建，可将初始密码告知本人");
        return "redirect:/employees";
    }

    @GetMapping("/{id}/edit")
    public String editForm(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user, Model model) {
        Employee employee = employeeService.getById(id);
        if (user.getRole() == Role.HR && employee.getRole() == Role.ADMIN) {
            throw new BusinessException("人事专员不能修改系统管理员账号");
        }
        model.addAttribute("form", employeeService.toForm(employee));
        prepareForm(model, user, employee.getId());
        return "employees/form";
    }

    @PostMapping("/{id}")
    public String update(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user,
                         @Valid @ModelAttribute("form") EmployeeForm form, BindingResult bindingResult,
                         Model model, RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            prepareForm(model, user, id);
            return "employees/form";
        }
        try {
            employeeService.update(id, form, user.getId());
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
            prepareForm(model, user, id);
            return "employees/form";
        }
        redirectAttributes.addFlashAttribute("success", "员工档案已更新");
        return "redirect:/employees";
    }

    @GetMapping("/{id}/toggle")
    public String disableForm(@PathVariable Long id, @RequestParam(defaultValue = "0") int page,
                              @AuthenticationPrincipal OaUserDetails user, Model model) {
        var preview = employeeService.handoverPreview(id, user.getId());
        if (preview == null) throw new BusinessException("该账号已停用，请刷新员工列表");
        model.addAttribute("handover", preview);
        model.addAttribute("person", employeeService.getById(id));
        model.addAttribute("page", Math.max(page, 0));
        if (!model.containsAttribute("form")) model.addAttribute("form", new EmployeeForm());
        return "employees/disable";
    }

    @PostMapping("/{id}/toggle")
    public String toggle(@PathVariable Long id, @RequestParam(defaultValue = "0") int page,
                         @RequestParam(required = false) Boolean expectedEnabled,
                         @ModelAttribute("form") EmployeeForm form, @AuthenticationPrincipal OaUserDetails user,
                         Model model, RedirectAttributes redirectAttributes) {
        boolean enabled;
        try {
            enabled = employeeService.toggleEnabled(id, user.getId(), expectedEnabled,
                    form.getCalendarAction(), form.getSuccessorId());
        } catch (BusinessException exception) {
            if (!Boolean.TRUE.equals(expectedEnabled)) throw exception;
            model.addAttribute("formError", exception.getMessage());
            return disableForm(id, page, user, model);
        }
        redirectAttributes.addFlashAttribute("success", enabled ? "账号已启用" : "账号已停用，待办和日程已处理");
        return "redirect:/employees?page=" + Math.max(page, 0);
    }

    @PostMapping("/{id}/reset-password")
    public String resetPassword(@PathVariable Long id, @RequestParam(defaultValue = "0") int page,
                                @AuthenticationPrincipal OaUserDetails user, RedirectAttributes redirectAttributes) {
        String temporary = employeeService.resetPassword(id, user.getId());
        redirectAttributes.addFlashAttribute("temporaryPassword", temporary);
        redirectAttributes.addFlashAttribute("resetUsername", employeeService.getById(id).getUsername());
        return "redirect:/employees?page=" + Math.max(page, 0);
    }

    private void prepareForm(Model model, OaUserDetails user, Long editingId) {
        List<Role> roles = Arrays.stream(Role.values())
                .filter(role -> user.getRole() == Role.ADMIN || role != Role.ADMIN)
                .toList();
        model.addAttribute("departments", departmentService.options());
        model.addAttribute("roles", roles);
        if (editingId != null && !editingId.equals(user.getId())) {
            model.addAttribute("handover", employeeService.handoverPreview(editingId, user.getId()));
        }
        model.addAttribute("editingId", editingId);
        model.addAttribute("editingSelf", editingId != null && editingId.equals(user.getId()));
    }
}
