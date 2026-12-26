package com.example.flowoa.web;

import java.util.List;
import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.CopyService;

@Controller
public class CopyController {
    private final CopyService copies;

    public CopyController(CopyService copies) { this.copies = copies; }

    @PostMapping("/applications/{id}/copies")
    public String share(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user,
                        @RequestParam(required = false) List<Long> ccIds, @RequestParam Map<String, String> params,
                        RedirectAttributes flash) {
        copies.share(id, user.getId(), ccIds);
        flash.addFlashAttribute("success", "已发送抄送摘要");
        return ApplicationOrigin.redirect(id, params);
    }

    @GetMapping("/copies")
    public String inbox(@AuthenticationPrincipal OaUserDetails user, @RequestParam(defaultValue = "false") boolean unread,
                        @RequestParam(defaultValue = "") String keyword, @RequestParam(defaultValue = "0") int page,
                        Model model) {
        model.addAttribute("items", copies.inbox(user.getId(), unread, keyword, page));
        model.addAttribute("unread", unread);
        model.addAttribute("keyword", keyword);
        return "copies";
    }

    @GetMapping("/copies/{id}")
    public String view(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user, Model model) {
        model.addAttribute("copy", copies.read(id, user.getId()));
        return "copies";
    }
}
