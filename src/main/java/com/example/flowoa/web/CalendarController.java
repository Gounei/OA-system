package com.example.flowoa.web;

import java.time.LocalDate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ScheduleService;

@Controller
public class CalendarController {
    private final ScheduleService schedule;

    public CalendarController(ScheduleService schedule) { this.schedule = schedule; }

    @GetMapping("/calendar/day")
    public String agenda(@AuthenticationPrincipal OaUserDetails user, @RequestParam LocalDate date, Model model) {
        if (date.getYear() < 1001 || date.getYear() > 9998) return "redirect:/calendar";
        model.addAttribute("selected", date);
        model.addAttribute("chosen", schedule.days(user.getId(), date, 1).getFirst());
        return "calendar :: agenda";
    }

    @GetMapping("/calendar")
    public String calendar(@AuthenticationPrincipal OaUserDetails user,
                           @RequestParam(required = false) LocalDate date, Model model) {
        LocalDate today = LocalDate.now();
        LocalDate selected = date == null ? today : date;
        if (selected.getYear() < 1001 || selected.getYear() > 9998) return "redirect:/calendar";
        LocalDate first = selected.withDayOfMonth(1);
        int offset = first.getDayOfWeek().getValue() - 1;
        int size = ((offset + selected.lengthOfMonth() + 6) / 7) * 7;
        var days = schedule.days(user.getId(), first.minusDays(offset), size);
        model.addAttribute("today", today);
        model.addAttribute("selected", selected);
        model.addAttribute("days", days);
        model.addAttribute("pendingInvites", schedule.pendingInvites(user.getId()));
        model.addAttribute("chosen", days.get(offset + selected.getDayOfMonth() - 1));
        return "calendar";
    }

    @GetMapping("/api/calendar/check")
    @ResponseBody
    public boolean overlap(@AuthenticationPrincipal OaUserDetails user,
                           @RequestParam LocalDate start, @RequestParam LocalDate end) {
        long count = java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1;
        if (count <= 0 || count > 365 || start.getYear() < 1000 || end.getYear() > 9999) return false;
        return schedule.overlap(user.getId(), start, end);
    }
}
