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
import org.springframework.web.util.UriComponentsBuilder;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.EmployeeEdit;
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

    /** 列表条件与员工实际任职字段分开传递，返回地址始终由本站固定路径生成。 */
    public record ListFilter(String keyword, Role role, Long departmentId, Boolean enabled, Integer page) {
        public String listUrl() { return listUrl(page); }

        public String listUrl(Integer number) {
            return url(UriComponentsBuilder.fromPath("/employees"), false, number);
        }

        public String formUrl(Long id, String action) {
            var link = UriComponentsBuilder.fromPath("/employees");
            if (id != null) link.pathSegment(id.toString());
            if ("editAssignment".equals(action)) link.pathSegment("edit").queryParam("section", "assignment");
            else if (!action.isEmpty()) link.pathSegment(action);
            return url(link, true, page);
        }

        private String url(UriComponentsBuilder link, boolean form, Integer number) {
            if (keyword != null && !keyword.isBlank()) link.queryParam(form ? "fromKeyword" : "keyword", "{keyword}");
            if (role != null) link.queryParam(form ? "fromRole" : "role", role.name());
            if (departmentId != null) link.queryParam(form ? "fromDepartment" : "departmentId", departmentId);
            if (enabled != null) link.queryParam(form ? "fromEnabled" : "enabled", enabled);
            if (number != null) link.queryParam("page", Math.max(0, number));
            return link.encode().buildAndExpand(keyword).toUriString();
        }
    }

    @ModelAttribute(value = "origin", binding = false)
    public ListFilter origin(@RequestParam(required = false) String fromKeyword,
                             @RequestParam(required = false) Role fromRole,
                             @RequestParam(required = false) Long fromDepartment,
                             @RequestParam(required = false) Boolean fromEnabled,
                             @RequestParam(required = false) Integer page) {
        return new ListFilter(fromKeyword, fromRole, fromDepartment, fromEnabled, page);
    }

    @GetMapping
    public String list(@RequestParam(required = false) String keyword,
                       @RequestParam(required = false) Role role,
                       @RequestParam(required = false) Long departmentId,
                       @RequestParam(required = false) Boolean enabled,
                       @RequestParam(defaultValue = "0") int page, Model model) {
        Page<Employee> employees = employeeService.search(keyword, role, departmentId, enabled, page);
        model.addAttribute("origin", new ListFilter(keyword, role, departmentId, enabled,
                employees.getNumber() == 0 ? null : employees.getNumber()));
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
        assignmentOptions(model, user);
        return "employees/form";
    }

    @PostMapping("/new")
    public String create(@AuthenticationPrincipal OaUserDetails user,
                         @ModelAttribute("origin") ListFilter origin,
                         @Valid @ModelAttribute("form") EmployeeForm form, BindingResult bindingResult,
                         Model model, RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            assignmentOptions(model, user);
            return "employees/form";
        }
        try {
            employeeService.create(form, user.getId());
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
            assignmentOptions(model, user);
            return "employees/form";
        }
        redirectAttributes.addFlashAttribute("success", "员工账号已创建");
        return "redirect:" + origin.listUrl();
    }

    @GetMapping("/{id}/edit")
    public String editForm(@PathVariable Long id, @RequestParam(defaultValue = "profile") String section,
                           @AuthenticationPrincipal OaUserDetails user, Model model) {
        return editView(id, user, model, "assignment".equals(section));
    }

    @PostMapping("/{id}")
    public String profile(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user,
                          @ModelAttribute("origin") ListFilter origin,
                          @Valid @ModelAttribute("form") EmployeeEdit.Profile form, BindingResult result,
                          Model model, RedirectAttributes redirectAttributes) {
        if (!result.hasErrors()) {
            try {
                employeeService.updateProfile(id, form, user.getId());
                redirectAttributes.addFlashAttribute("success", "员工基本资料已更新");
                return "redirect:" + origin.listUrl();
            } catch (BusinessException exception) {
                model.addAttribute("formError", exception.getMessage());
            }
        }
        return editView(id, user, model, false);
    }

    @PostMapping("/{id}/assignment")
    public String assignment(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user,
                             @ModelAttribute("origin") ListFilter origin,
                             @Valid @ModelAttribute("form") EmployeeEdit.Assignment form, BindingResult result,
                             Model model, RedirectAttributes redirectAttributes) {
        if (!result.hasErrors()) {
            try {
                employeeService.updateAssignment(id, form, user.getId());
                redirectAttributes.addFlashAttribute("success", "任职与权限已更新");
                return "redirect:" + origin.listUrl();
            } catch (BusinessException exception) {
                model.addAttribute("formError", exception.getMessage());
            }
        }
        return editView(id, user, model, true);
    }

    private String editView(Long id, OaUserDetails user, Model model, boolean assignment) {
        Employee employee = employeeService.getById(id);
        if (user.getRole() == Role.HR && employee.getRole() == Role.ADMIN) {
            throw new BusinessException("人事专员不能修改系统管理员账号");
        }
        if (model.getAttribute("form") == null) {
            if (model.asMap().remove(BindingResult.MODEL_KEY_PREFIX + "form") != null) {
                model.addAttribute("formError", "请核对最新员工资料后重新提交");
            }
            model.addAttribute("form", assignment
                    ? EmployeeEdit.Assignment.of(employee) : EmployeeEdit.Profile.of(employee));
        }
        model.addAttribute("person", employee);
        model.addAttribute("editingId", id);
        model.addAttribute("assignment", assignment);
        model.addAttribute("editingSelf", id.equals(user.getId()));
        if (assignment) {
            assignmentOptions(model, user);
            if (!id.equals(user.getId())) {
                model.addAttribute("impact", employeeService.approvalPreview(id, user.getId()));
            }
        }
        return "employees/form";
    }

    @GetMapping("/{id}/toggle")
    public String disableForm(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user, Model model) {
        var preview = employeeService.handoverPreview(id, user.getId());
        if (preview == null) throw new BusinessException("该账号已停用，请刷新员工列表");
        model.addAttribute("handover", preview);
        model.addAttribute("impact", employeeService.approvalPreview(id, user.getId()));
        model.addAttribute("person", employeeService.getById(id));
        if (!model.containsAttribute("form")) model.addAttribute("form", new EmployeeEdit.Handover(null, null));
        return "employees/disable";
    }

    @PostMapping("/{id}/toggle")
    public String toggle(@PathVariable Long id, @RequestParam(defaultValue = "0") int page,
                         @ModelAttribute("origin") ListFilter origin,
                         @RequestParam Boolean expectedEnabled, @RequestParam Long revision,
                         @ModelAttribute("form") EmployeeEdit.Handover form, BindingResult result,
                         @AuthenticationPrincipal OaUserDetails user, Model model, RedirectAttributes redirectAttributes) {
        if (result.hasErrors()) throw new BusinessException("交接信息无效，请重新选择");
        boolean enabled;
        try {
            enabled = employeeService.toggleEnabled(id, user.getId(), expectedEnabled,
                    form.calendarAction(), form.successorId(), revision);
        } catch (BusinessException exception) {
            if (!Boolean.TRUE.equals(expectedEnabled)) throw exception;
            model.addAttribute("formError", exception.getMessage());
            return disableForm(id, user, model);
        }
        redirectAttributes.addFlashAttribute("success", enabled ? "账号已启用" : "账号已停用，待办和日程已处理");
        return "redirect:" + origin.listUrl(page);
    }

    @PostMapping("/{id}/reset-password")
    public String resetPassword(@PathVariable Long id, @RequestParam(defaultValue = "0") int page,
                                @ModelAttribute("origin") ListFilter origin,
                                @RequestParam Long revision, @AuthenticationPrincipal OaUserDetails user,
                                RedirectAttributes redirectAttributes) {
        String temporary = employeeService.resetPassword(id, user.getId(), revision);
        redirectAttributes.addFlashAttribute("temporaryPassword", temporary);
        redirectAttributes.addFlashAttribute("resetUsername", employeeService.getById(id).getUsername());
        return "redirect:" + origin.listUrl(page);
    }

    private void assignmentOptions(Model model, OaUserDetails user) {
        List<Role> roles = Arrays.stream(Role.values())
                .filter(role -> user.getRole() == Role.ADMIN || role != Role.ADMIN)
                .toList();
        model.addAttribute("departments", departmentService.options());
        model.addAttribute("roles", roles);
    }
}
