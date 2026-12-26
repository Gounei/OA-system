package com.example.flowoa.web;

import java.time.LocalDate;
import java.time.LocalDateTime;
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
import com.example.flowoa.service.MeetingMinutesService;
import com.example.flowoa.service.WorkTaskService;

@Controller
@RequestMapping("/calendar")
public class EventController {
    private final EventService service;
    private final ContactService contacts;
    private final MeetingMinutesService minutes;
    private final WorkTaskService tasks;
    private final MeetingRoomRepository rooms;
    private final EmployeeRepository employees;
    private final MeetingInviteRepository invites;

    public EventController(EventService service, MeetingRoomRepository rooms, EmployeeRepository employees,
                           MeetingInviteRepository invites, ContactService contacts,
                           MeetingMinutesService minutes, WorkTaskService tasks) {
        this.minutes = minutes;
        this.tasks = tasks;
        this.contacts = contacts;
        this.service = service;
        this.rooms = rooms;
        this.employees = employees;
        this.invites = invites;
    }

    @GetMapping("/new")
    public String create(@AuthenticationPrincipal OaUserDetails user, @RequestParam(required = false) LocalDate date,
                         @RequestParam(defaultValue = "false") boolean meeting,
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
        return editor(user.getId(), null, form, model);
    }

    @GetMapping("/events/{id}/edit")
    public String edit(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id, Model model) {
        return editor(user.getId(), id, service.edit(id, user.getId()), model);
    }

    private String editor(Long actor, Long id, EventForm form, Model model) {
        model.addAttribute("form", form);
        model.addAttribute("editing", id);
        if (form.isMeeting()) model.addAttribute("rooms", rooms.findByEnabledTrueOrderByName());
        var ids = form.getGuestIds();
        model.addAttribute("people", ids == null || ids.isEmpty() ? java.util.List.of() :
                employees.findByEnabledTrueAndIdInAndIdNot(ids.stream().limit(50).toList(), actor));
        model.addAttribute("units", employees.activeUnits(actor));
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

    @PostMapping("/suggestions")
    @ResponseBody
    public ResponseEntity<?> suggestions(@AuthenticationPrincipal OaUserDetails user,
            @RequestParam(required = false) Long editing, @ModelAttribute EventForm form, BindingResult binding) {
        try {
            if (binding.hasErrors()) throw new BusinessException("请检查会议时间和人员选择");
            return ResponseEntity.ok(Map.of("actor", user.getId(), "options", service.suggestions(user.getId(), editing, form)));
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
            boolean shared = form.isInviteParticipants() && form.getGuestIds() != null && !form.getGuestIds().isEmpty();
            flash.addFlashAttribute("success", form.isMeeting() ? "会议已保存" : shared ? "日程已保存，已通知参与人" : "日程已保存");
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
        model.addAttribute("canOpenMinutes", minutes.canOpen(view));
        model.addAttribute("event", view.event());
        boolean ended = !view.event().getEndsAt().isAfter(LocalDateTime.now());
        model.addAttribute("ended", ended);
        if (view.owner() && view.event().isMeeting() && !ended && !view.event().isCancelled()) {
            model.addAttribute("external", contacts.recipients(user.getId()));
        }
        model.addAttribute("accepted", view.guests().stream().filter(i -> "ACCEPTED".equals(i.getResponse())).count());
        return "calendar/detail";
    }

    @GetMapping("/events/{id}/minutes")
    public String minutes(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
            @RequestParam(required = false) Integer version, @RequestParam(defaultValue = "false") boolean edit,
            Model model) {
        var view = minutes.read(id, user.getId(), version);
        boolean editing = view.owner() && version == null && (edit || view.edition() == 0);
        return minutesPage(view, user.getId(), editing, view.content(), model);
    }

    private String minutesPage(MeetingMinutesService.View view, Long actorId, boolean editing, String content, Model model) {
        model.addAttribute("minutes", view);
        model.addAttribute("event", view.event());
        model.addAttribute("editing", editing);
        model.addAttribute("content", content);
        model.addAttribute("limit", MeetingMinutesService.MAX_LENGTH);
        model.addAttribute("actions", tasks.meetingActions(view.event().getId(), actorId));
        return "calendar/minutes";
    }

    @PostMapping("/events/{id}/minutes")
    public String saveMinutes(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
            @RequestParam long eventRevision, @RequestParam long editVersion, @RequestParam String content,
            @RequestParam String action, Model model, RedirectAttributes flash) {
        boolean publish = "publish".equals(action);
        try {
            if (!publish && !"draft".equals(action)) throw new BusinessException("请选择保存草稿或发布");
            int edition = minutes.save(id, user.getId(), eventRevision, editVersion, content, publish);
            flash.addFlashAttribute("success", publish ? "第 " + edition + " 版会议纪要已发布" : "会议纪要草稿已保存");
            return "redirect:/calendar/events/" + id + "/minutes";
        } catch (BusinessException ex) {
            var view = minutes.read(id, user.getId(), null);
            if (!view.owner()) throw ex;
            model.addAttribute("formError", ex.getMessage());
            model.addAttribute("stale", view.event().getRevision() != eventRevision || view.editVersion() != editVersion);
            return minutesPage(view, user.getId(), true, content, model);
        }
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
        var detail = service.detail(id, user.getId());
        service.cancel(id, user.getId(), revision);
        flash.addFlashAttribute("success", detail.event().isMeeting() ? "会议已取消" : detail.guests().isEmpty() ? "日程已删除" : "日程已取消，已通知参与人");
        return "redirect:/calendar?date=" + detail.event().getStartsAt().toLocalDate();
    }

    @GetMapping("/invitations")
    public String invitations(@AuthenticationPrincipal OaUserDetails user, Model model) {
        model.addAttribute("invites", invites.upcoming(user.getId(), LocalDateTime.now()));
        return "calendar/invitations";
    }

    @GetMapping("/rooms")
    @PreAuthorize("hasRole('ADMIN')")
    public String rooms(@RequestParam(required = false) Long edit, Model model) {
        if (edit != null) model.addAttribute("editing", rooms.findById(edit)
                .orElseThrow(() -> new BusinessException("会议室不存在")));
        model.addAttribute("rooms", rooms.findAllByOrderByName());
        return "calendar/rooms";
    }

    @PostMapping("/rooms/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public String editRoom(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id, @RequestParam long revision,
                           @RequestParam String name, @RequestParam int capacity, Model model, RedirectAttributes flash) {
        try {
            service.editRoom(user.getId(), id, revision, name, capacity);
        } catch (BusinessException ex) {
            model.addAttribute("roomError", ex.getMessage());
            model.addAttribute("attemptName", name);
            model.addAttribute("attemptCapacity", capacity);
            return rooms(id, model);
        }
        flash.addFlashAttribute("success", "会议室已更新");
        return "redirect:/calendar/rooms";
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
