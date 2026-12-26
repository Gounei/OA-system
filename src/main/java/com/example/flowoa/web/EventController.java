package com.example.flowoa.web;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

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
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.dto.EventForm;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.repository.MeetingInviteRepository;
import com.example.flowoa.repository.MeetingRoomRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ContactService;
import com.example.flowoa.service.EventService;

@Controller
@RequestMapping("/calendar")
public class EventController {
    private final EventService service;
    private final ContactService contacts;
    private final MeetingRoomRepository rooms;
    private final EmployeeRepository employees;
    private final MeetingInviteRepository invites;

    public EventController(EventService service, MeetingRoomRepository rooms, EmployeeRepository employees,
                           MeetingInviteRepository invites, ContactService contacts) {
        this.contacts = contacts;
        this.service = service;
        this.rooms = rooms;
        this.employees = employees;
        this.invites = invites;
    }

    @GetMapping("/new")
    public String create(@AuthenticationPrincipal OaUserDetails user, @RequestParam(required = false) LocalDate date,
                         @RequestParam(defaultValue = "false") boolean meeting, @RequestParam(required = false) Long guest,
                         Model model) {
        var now = LocalDateTime.now();
        var selected = date == null ? now.toLocalDate() : date;
        var start = selected.atTime(9, 0);
        if (selected.equals(now.toLocalDate()) && start.isBefore(now)) {
            start = now.withSecond(0).withNano(0).plusMinutes(30 - now.getMinute() % 30);
        }
        var form = new EventForm();
        form.setStartDate(start.toLocalDate());
        form.setStartTime(start.toLocalTime().toString());
        form.setEndDate(start.plusHours(1).toLocalDate());
        form.setEndTime(start.plusHours(1).toLocalTime().toString());
        form.setMeeting(meeting);
        if (meeting && guest != null && !guest.equals(user.getId())) form.setGuestIds(List.of(guest));
        return editor(user.getId(), null, form, model);
    }

    @GetMapping("/events/{id}/edit")
    public String edit(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id, Model model) {
        return editor(user.getId(), id, service.edit(id, user.getId()), model);
    }

    private String editor(Long actor, Long id, EventForm form, Model model) {
        model.addAttribute("form", form);
        model.addAttribute("editing", id);
        if (form.isMeeting()) {
            model.addAttribute("rooms", rooms.findByEnabledTrueOrderByName());
            model.addAttribute("people", employees.directory().stream().filter(p -> !actor.equals(p.getId())).toList());
        }
        return "calendar/form";
    }

    @PostMapping("/availability")
    @ResponseBody
    public ResponseEntity<?> availability(@AuthenticationPrincipal OaUserDetails user,
            @RequestParam(required = false) Long editing, @ModelAttribute EventForm form, BindingResult binding) {
        try {
            if (binding.hasErrors()) throw new BusinessException("请检查日期和时间");
            return ResponseEntity.ok(service.availability(user.getId(), editing, form));
        } catch (BusinessException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping({"/events", "/events/{id}"})
    public String save(@AuthenticationPrincipal OaUserDetails user, @PathVariable(required = false) Long id,
            @ModelAttribute("form") EventForm form, BindingResult binding, Model model, RedirectAttributes flash) {
        try {
            if (binding.hasErrors()) throw new BusinessException("请检查日期、时间和人员选择");
            Long saved = service.save(user.getId(), id, form);
            flash.addFlashAttribute("success", form.isMeeting() ? "会议已保存" : "日程已保存");
            return "redirect:/calendar/events/" + saved;
        } catch (BusinessException e) {
            model.addAttribute("formError", e.getMessage());
            return editor(user.getId(), id, form, model);
        }
    }

    @GetMapping("/events/{id}")
    public String view(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id, Model model) {
        var view = service.detail(id, user.getId());
        model.addAttribute("view", view);
        model.addAttribute("event", view.event());
        boolean ended = !view.event().getEndsAt().isAfter(LocalDateTime.now());
        model.addAttribute("ended", ended);
        if (view.owner() && view.event().isMeeting() && !ended && !view.event().isCancelled()) {
            model.addAttribute("external", contacts.recipients(user.getId()));
        }
        model.addAttribute("accepted", view.guests().stream().filter(i -> "ACCEPTED".equals(i.getResponse())).count());
        return "calendar/detail";
    }

    @PostMapping("/events/{id}/reply")
    public String reply(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
            @RequestParam long revision, @RequestParam String response, RedirectAttributes flash) {
        service.respond(id, user.getId(), revision, response);
        flash.addFlashAttribute("success", "ACCEPTED".equals(response) ? "已接受邀请" : "已拒绝邀请，日历已更新");
        return "redirect:/calendar/events/" + id;
    }

    @PostMapping("/events/{id}/cancel")
    public String cancel(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
                         @RequestParam long revision, RedirectAttributes flash) {
        var event = service.detail(id, user.getId()).event();
        service.cancel(id, user.getId(), revision);
        flash.addFlashAttribute("success", event.isMeeting() ? "会议已取消，已通知参会人" : "日程已删除");
        return "redirect:/calendar?date=" + event.getStartsAt().toLocalDate();
    }

    @GetMapping("/invitations")
    public String invitations(@AuthenticationPrincipal OaUserDetails user, Model model) {
        model.addAttribute("invites", invites.upcoming(user.getId(), LocalDateTime.now()));
        return "calendar/invitations";
    }

    @GetMapping("/rooms")
    @PreAuthorize("hasRole('ADMIN')")
    public String rooms(Model model) {
        model.addAttribute("rooms", rooms.findAllByOrderByName());
        return "calendar/rooms";
    }

    @PostMapping("/rooms")
    @PreAuthorize("hasRole('ADMIN')")
    public String room(@AuthenticationPrincipal OaUserDetails user, @RequestParam(required = false) Long roomId,
                       @RequestParam(defaultValue = "") String name, @RequestParam(defaultValue = "0") int capacity,
                       @RequestParam(defaultValue = "false") boolean enabled, RedirectAttributes flash) {
        service.manageRoom(user.getId(), roomId, name, capacity, enabled);
        flash.addFlashAttribute("success", "会议室已更新");
        return "redirect:/calendar/rooms";
    }
}
