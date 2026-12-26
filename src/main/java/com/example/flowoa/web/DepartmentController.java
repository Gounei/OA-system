package com.example.flowoa.web;

import org.springframework.http.ResponseEntity;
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

import com.example.flowoa.domain.Department;
import com.example.flowoa.dto.DepartmentForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.DepartmentService;

import jakarta.validation.Valid;

@Controller
@RequestMapping("/departments")
@PreAuthorize("hasAnyRole('ADMIN','HR')")
public class DepartmentController {

    private final DepartmentService departmentService;

    public DepartmentController(DepartmentService departmentService) {
        this.departmentService = departmentService;
    }

    @GetMapping
    public String list(Model model) {
        model.addAttribute("departments", departmentService.tree().nodes());
        model.addAttribute("employeeCounts", departmentService.employeeCounts());
        return "departments/list";
    }

    @GetMapping("/new")
    public String createForm(@RequestParam(required = false) Long parentId, Model model) {
        var form = new DepartmentForm();
        if (parentId != null) form.setParentId(departmentService.getById(parentId).getId());
        model.addAttribute("form", form);
        prepareForm(model, null);
        return "departments/form";
    }

    @PostMapping("/new")
    public String create(@Valid @ModelAttribute("form") DepartmentForm form, BindingResult bindingResult,
                         @AuthenticationPrincipal OaUserDetails user, Model model,
                         RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            prepareForm(model, null);
            return "departments/form";
        }
        try {
            departmentService.create(form, user.getId());
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
            prepareForm(model, null);
            return "departments/form";
        }
        redirectAttributes.addFlashAttribute("success", "部门已创建");
        return "redirect:/departments";
    }

    @GetMapping("/{id}/edit")
    public String editForm(@PathVariable Long id, Model model) {
        Department department = departmentService.getById(id);
        model.addAttribute("form", departmentService.toForm(department));
        prepareForm(model, id);
        return "departments/form";
    }

    @GetMapping("/{id}/impact")
    public ResponseEntity<?> impact(@PathVariable Long id, @RequestParam(required = false) Long managerId,
                                    @RequestParam(required = false) Long delegateId) {
        try {
            return ResponseEntity.ok(departmentService.approvalPreview(id, managerId, delegateId));
        } catch (BusinessException error) {
            return ResponseEntity.badRequest().body(java.util.Map.of("message", error.getMessage()));
        }
    }

    @PostMapping("/{id}")
    public String update(@PathVariable Long id, @Valid @ModelAttribute("form") DepartmentForm form,
                         BindingResult bindingResult, @AuthenticationPrincipal OaUserDetails user, Model model,
                         RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            prepareForm(model, id);
            return "departments/form";
        }
        try {
            departmentService.update(id, form, user.getId());
        } catch (BusinessException exception) {
            model.addAttribute("formError", exception.getMessage());
            prepareForm(model, id);
            return "departments/form";
        }
        redirectAttributes.addFlashAttribute("success", "部门信息已更新");
        return "redirect:/departments";
    }

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user,
                         @RequestParam(required = false) Long revision, RedirectAttributes redirectAttributes) {
        departmentService.delete(id, user.getId(), revision);
        redirectAttributes.addFlashAttribute("success", "部门已删除");
        return "redirect:/departments";
    }

    private void prepareForm(Model model, Long editingId) {
        model.addAttribute("parents", departmentService.tree().parentOptions(editingId));
        model.addAttribute("managers", departmentService.findAvailableManagers());
        model.addAttribute("editingId", editingId);
    }
}
