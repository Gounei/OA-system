package com.example.flowoa.web;

import java.util.Locale;

import org.springframework.data.domain.PageRequest;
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

import com.example.flowoa.dto.ContactForm;
import com.example.flowoa.mail.MailDirectory;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.service.DepartmentService;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ContactService;

@Controller
@RequestMapping("/contacts")
public class ContactController {
    private final ContactService partners;
    private final MailDirectory mail;
    private final EmployeeRepository employees;
    private final DepartmentService departments;

    public ContactController(ContactService partners, EmployeeRepository employees, DepartmentService departments,
                             MailDirectory mail) {
        this.partners = partners;
        this.mail = mail;
        this.employees = employees;
        this.departments = departments;
    }

    @GetMapping
    public String list(@AuthenticationPrincipal OaUserDetails user, @RequestParam(defaultValue = "internal") String group,
                       @RequestParam(required = false) Long dept, @RequestParam(defaultValue = "") String keyword,
                       @RequestParam(defaultValue = "false") boolean includeChildren,
                       @RequestParam(defaultValue = "false") boolean archived, @RequestParam(defaultValue = "0") int page,
                       Model model) {
        model.addAttribute("group", group);
        model.addAttribute("dept", dept);
        model.addAttribute("keyword", keyword.strip());
        model.addAttribute("archived", archived);
        if ("internal".equals(group)) {
            var tree = departments.tree();
            var unit = dept == null ? null : tree.require(dept);
            model.addAttribute("units", tree.nodes());
            model.addAttribute("unit", unit);
            model.addAttribute("includeChildren", includeChildren);
            String term = "%" + keyword.strip().toLowerCase(Locale.ROOT)
                    .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            var paging = PageRequest.of(PageSupport.clamp(page), 12);
            var colleagues = includeChildren && unit != null && unit.hasChildren()
                    ? employees.colleaguesIn(tree.subtree(dept), term, paging)
                    : employees.colleagues(dept, term, paging);
            model.addAttribute("items", colleagues);
            model.addAttribute("mailAddresses", mail.available(user, colleagues.getContent()));
        } else {
            model.addAttribute("items", partners.search(user.getId(), group, archived, keyword, page));
        }
        return "contacts/list";
    }

    @GetMapping("/new")
    public String add(@RequestParam(defaultValue = "upstream") String group, Model model) {
        var form = new ContactForm();
        form.setDirection("downstream".equals(group) ? group : "upstream");
        model.addAttribute("form", form);
        return "contacts/form";
    }

    @GetMapping("/{id}/edit")
    public String edit(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id, Model model) {
        model.addAttribute("form", partners.edit(user.getId(), id));
        model.addAttribute("editing", id);
        return "contacts/form";
    }

    @PostMapping({"", "/{id}"})
    public String save(@AuthenticationPrincipal OaUserDetails user, @PathVariable(required = false) Long id,
                       @ModelAttribute("form") ContactForm form, BindingResult binding, Model model, RedirectAttributes flash) {
        try {
            if (binding.hasErrors()) throw new BusinessException("请核对联系人信息");
            var contact = partners.save(user.getId(), id, form);
            flash.addFlashAttribute("success", "联系人已保存");
            return "redirect:/contacts?group=" + contact.getDirection();
        } catch (BusinessException e) {
            model.addAttribute("formError", e.getMessage());
            model.addAttribute("editing", id);
            return "contacts/form";
        }
    }

    @PostMapping("/{id}/archive")
    public String archive(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                          @RequestParam long revision, @RequestParam boolean archived, RedirectAttributes flash) {
        String group = partners.archive(user.getId(), id, revision, archived);
        flash.addFlashAttribute("success", archived ? "联系人已归档" : "联系人已恢复");
        return "redirect:/contacts?group=" + group;
    }
}
