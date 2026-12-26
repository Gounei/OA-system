package com.example.flowoa.web;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.dto.BulletinForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.BulletinRepository.DepartmentChoice;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.BulletinService;

@Controller
@RequestMapping("/bulletins")
public class BulletinController {
    private final BulletinService service;

    public BulletinController(BulletinService service) {
        this.service = service;
    }

    // 旧收藏、邮件和书签都定位到消息中心内的原分类，只保留已知的筛选项。
    @GetMapping
    public String list(@RequestParam(defaultValue = "received") String scope,
                       @RequestParam(defaultValue = "all") String kind, @RequestParam(defaultValue = "all") String state,
                       @RequestParam(defaultValue = "") String keyword, @RequestParam(defaultValue = "0") int page,
                       RedirectAttributes redirect) {
        redirect.addAttribute("scope", "sent".equals(scope) ? "sent" : "received");
        if (!"all".equals(kind)) redirect.addAttribute("kind", kind);
        if (!"all".equals(state)) redirect.addAttribute("state", state);
        if (!keyword.isBlank()) redirect.addAttribute("keyword", keyword);
        if (page > 0) redirect.addAttribute("page", page);
        return "redirect:/notifications";
    }

    @GetMapping("/new")
    @PreAuthorize("hasAnyRole('ADMIN','HR')")
    public String compose(@AuthenticationPrincipal OaUserDetails user, Model model) {
        var form = new BulletinForm();
        form.setSubmissionId(UUID.randomUUID());
        model.addAttribute("form", form);
        return editor(user.getId(), model);
    }

    private String editor(Long actor, Model model) {
        var choices = service.choices(actor);
        model.addAttribute("choices", choices);
        model.addAttribute("total", choices.stream().mapToLong(DepartmentChoice::getMembers).sum());
        return "bulletins/form";
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','HR')")
    public String publish(@AuthenticationPrincipal OaUserDetails user, @ModelAttribute("form") BulletinForm form,
                          BindingResult binding, Model model, RedirectAttributes flash) {
        try {
            if (binding.hasErrors()) throw new BusinessException("请检查表单内容，或重新打开发布页");
            service.publish(user.getId(), form);
            flash.addFlashAttribute("success", "发布成功，已向接收人发送站内消息");
            return "redirect:/notifications?scope=sent";
        } catch (BusinessException e) {
            model.addAttribute("formError", e.getMessage());
            return editor(user.getId(), model);
        }
    }

    @GetMapping("/{id}")
    public String detail(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                         @RequestParam(defaultValue = "all") String state,
                         @RequestParam(defaultValue = "0") int page, Model model) {
        var detail = service.detail(user.getId(), id, state, page);
        if (detail.noticesRead() > 0 && model.getAttribute("unreadCount") instanceof Number unread) {
            model.addAttribute("unreadCount", Math.max(0, unread.longValue() - detail.noticesRead()));
        }
        model.addAttribute("detail", detail);
        model.addAttribute("b", detail.bulletin());
        model.addAttribute("recipient", detail.recipient());
        model.addAttribute("progress", detail.progress());
        model.addAttribute("people", detail.people());
        return "bulletins/detail";
    }

    @PostMapping("/{id}/sign")
    public String sign(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                       @RequestParam long revision, RedirectAttributes flash) {
        try {
            service.sign(user.getId(), id, revision);
            flash.addFlashAttribute("success", "已签收");
            return "redirect:/bulletins/" + id;
        } catch (BusinessException e) {
            flash.addFlashAttribute("error", e.getMessage());
            return "redirect:/notifications?scope=received";
        }
    }

    @PostMapping("/{id}/withdraw")
    @PreAuthorize("hasAnyRole('ADMIN','HR')")
    public String withdraw(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                           @RequestParam long revision, @RequestParam String reason, RedirectAttributes flash) {
        try {
            service.withdraw(user.getId(), id, revision, reason);
            flash.addFlashAttribute("success", "已撤回，原有阅读及签收记录已保留");
        } catch (BusinessException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/bulletins/" + id;
    }
}
