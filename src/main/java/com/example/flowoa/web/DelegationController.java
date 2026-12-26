package com.example.flowoa.web;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.DelegationService;

@Controller
@RequestMapping("/delegations")
@PreAuthorize("hasAnyRole('ADMIN','HR')")
public class DelegationController {
    private final DelegationService service;

    public DelegationController(DelegationService service) {
        this.service = service;
    }

    public record Form(String pair, @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate, String startTime,
                       @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate, String endTime, String reason) {}

    @GetMapping
    public String list(@AuthenticationPrincipal OaUserDetails user,
                       @RequestParam(defaultValue = "0") int page, Model model) {
        var now = LocalDateTime.now().withSecond(0).withNano(0);
        String time = now.toLocalTime().toString();
        model.addAttribute("form", new Form("", now.toLocalDate(), time, now.toLocalDate().plusDays(1), time, ""));
        return render(user, page, model);
    }

    private String render(OaUserDetails user, int page, Model model) {
        var desk = service.desk(user.getId(), page);
        model.addAttribute("choices", desk.choices());
        model.addAttribute("history", desk.history());
        model.addAttribute("now", desk.now());
        return "delegations";
    }

    private LocalDateTime time(LocalDate date, String time) {
        if (date == null || time == null || time.length() != 5)
            throw new BusinessException("请填写完整的日期和时间");
        return date.atTime(LocalTime.parse(time));
    }

    @PostMapping
    public String create(@AuthenticationPrincipal OaUserDetails user,
                         @ModelAttribute("form") Form form, BindingResult binding,
                         Model model, RedirectAttributes flash) {
        try {
            if (binding.hasErrors()) throw new BusinessException("请检查起止日期");
            service.create(user.getId(), form.pair(), time(form.startDate(), form.startTime()),
                    time(form.endDate(), form.endTime()), form.reason());
            flash.addFlashAttribute("success", "代理安排已保存");
            return "redirect:/delegations";
        } catch (BusinessException e) {
            model.addAttribute("formError", e.getMessage());
        } catch (DateTimeException e) {
            model.addAttribute("formError", "请输入有效时间，例如 09:30");
        }
        return render(user, 0, model);
    }

    @PostMapping("/{id}/revoke")
    public String revoke(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id, RedirectAttributes flash) {
        try {
            service.revoke(user.getId(), id);
            flash.addFlashAttribute("success", "代理安排已撤销，已分配的待办保持不变");
        } catch (BusinessException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/delegations";
    }
}
