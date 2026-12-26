package com.example.flowoa.service;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.PartnerContact;
import com.example.flowoa.domain.Role;
import com.example.flowoa.dto.ContactForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.PartnerContactRepository;

@Service
public class ContactService {
    private final PartnerContactRepository contacts;
    private final EmployeeRepository employees;
    private final AuditService audit;

    public ContactService(PartnerContactRepository contacts, EmployeeRepository employees, AuditService audit) {
        this.contacts = contacts;
        this.employees = employees;
        this.audit = audit;
    }

    private Employee active(Long actor) {
        return employees.findById(actor).filter(Employee::isEnabled).orElseThrow(() -> new BusinessException("账号不可用"));
    }

    private void direction(String value) {
        if (!"upstream".equals(value) && !"downstream".equals(value)) throw new BusinessException("请选择上下游分类");
    }

    private void check(PartnerContact c, Employee actor) {
        if (!c.getOwner().getId().equals(actor.getId())
                && !(actor.getRole() == Role.ADMIN && "COMPANY".equals(c.getVisibility()))) {
            throw new BusinessException("无权维护该联系人");
        }
    }

    @Transactional(readOnly = true)
    public Page<PartnerContact> search(Long actor, String group, boolean archived, String keyword, int page) {
        direction(group);
        return contacts.search(group, archived, actor, active(actor).getDepartment().getId(),
                "%" + keyword.strip().toLowerCase(Locale.ROOT) + "%", PageRequest.of(Math.max(0, page), 12));
    }

    @Transactional(readOnly = true)
    public ContactForm edit(Long actor, Long id) {
        var c = contacts.findById(id).orElseThrow(() -> new BusinessException("联系人不存在"));
        check(c, active(actor));
        var form = new ContactForm();
        form.setDirection(c.getDirection());
        form.setCompany(c.getCompany());
        form.setName(c.getName());
        form.setPosition(c.getPosition());
        form.setPhone(c.getPhone());
        form.setEmail(c.getEmail());
        form.setNotes(c.getNotes());
        form.setVisibility(c.getVisibility());
        form.setRevision(c.getRevision());
        return form;
    }

    private String text(String raw, int max) {
        var value = raw == null ? "" : raw.strip();
        if (value.length() > max) throw new BusinessException("填写内容超过 " + max + " 个字符");
        return value;
    }

    private PartnerContact locked(Long id, Employee actor, Long revision) {
        var c = contacts.lockById(id).orElseThrow(() -> new BusinessException("联系人不存在"));
        check(c, actor);
        if (!Objects.equals(revision, c.getRevision())) throw new BusinessException("联系人已更新，请刷新后重试");
        return c;
    }

    @Transactional
    public PartnerContact save(Long actor, Long id, ContactForm form) {
        var employee = active(actor);
        direction(form.getDirection());
        var c = id == null ? new PartnerContact() : locked(id, employee, form.getRevision());
        if (c.isArchived()) throw new BusinessException("联系人已归档，请先恢复");
        if (form.getVisibility() == null || !Set.of("PRIVATE", "DEPARTMENT", "COMPANY").contains(form.getVisibility())) {
            throw new BusinessException("请选择可见范围");
        }
        if (id == null) c.setOwner(employee);
        if (!c.getOwner().getId().equals(actor) && !"COMPANY".equals(form.getVisibility())) {
            throw new BusinessException("仅录入人可以更改可见范围");
        }
        c.setDirection(form.getDirection());
        c.setCompany(text(form.getCompany(), 100));
        c.setName(text(form.getName(), 50));
        c.setPosition(text(form.getPosition(), 60));
        c.setPhone(text(form.getPhone(), 30));
        c.setEmail(text(form.getEmail(), 120));
        c.setNotes(text(form.getNotes(), 300));
        if (c.getCompany().isEmpty() || c.getName().isEmpty()) throw new BusinessException("请填写公司和联系人姓名");
        if (c.getEmail().isEmpty() && c.getPhone().isEmpty()) throw new BusinessException("电话和邮箱至少填写一项");
        if (!c.getEmail().isEmpty() && !c.getEmail().matches("[\\p{L}\\d._+%-]+@[\\p{L}\\d.-]+\\.[\\p{L}]{2,}")) {
            throw new BusinessException("请输入有效邮箱地址");
        }
        if (!c.getPhone().isEmpty() && !c.getPhone().matches("(?=(?:\\D*\\d){3})[+\\d ()#-]+")) {
            throw new BusinessException("请输入有效电话号码");
        }
        if (!form.getVisibility().equals(c.getVisibility())) {
            c.setDepartmentId("DEPARTMENT".equals(form.getVisibility()) ? employee.getDepartment().getId() : null);
        }
        c.setVisibility(form.getVisibility());
        contacts.saveAndFlush(c);
        audit.record(employee, id == null ? "新建联系人" : "编辑联系人", "上下游联系人", c.getId(), c.getVisibilityLabel());
        return c;
    }

    @Transactional
    public String archive(Long actor, Long id, long revision, boolean archived) {
        var employee = active(actor);
        var contact = locked(id, employee, revision);
        contact.setArchived(archived);
        audit.record(employee, archived ? "归档联系人" : "恢复联系人", "上下游联系人", id, contact.getVisibilityLabel());
        return contact.getDirection();
    }

    @Transactional(readOnly = true)
    public List<PartnerContactRepository.Recipient> recipients(Long actor) {
        return contacts.recipients(actor, active(actor).getDepartment().getId());
    }
}
