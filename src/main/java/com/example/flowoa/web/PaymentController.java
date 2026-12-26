package com.example.flowoa.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.FulfillmentService;
import com.example.flowoa.service.PaymentService;

@Controller
@RequestMapping("/payments")
public class PaymentController {
    private final PaymentService payments;
    private final FulfillmentService fulfillment;

    public PaymentController(PaymentService payments, FulfillmentService fulfillment) {
        this.payments = payments;
        this.fulfillment = fulfillment;
    }

    @GetMapping
    public String list(@AuthenticationPrincipal OaUserDetails user, @RequestParam(defaultValue = "false") boolean paid,
            @RequestParam(defaultValue = "") String keyword, @RequestParam(defaultValue = "0") int page, Model model) {
        var items = payments.list(user.getId(), paid, keyword, page);
        model.addAttribute("items", items);
        model.addAttribute("fulfillment", fulfillment.summarize(items.getContent()));
        model.addAttribute("readable", fulfillment.readableExpenses(items.getContent(), user.getId()));
        model.addAttribute("paid", paid);
        model.addAttribute("keyword", keyword);
        return "payments";
    }

    @PostMapping("/{id}")
    public String register(@AuthenticationPrincipal OaUserDetails user, @PathVariable Long id,
            @RequestParam String receipt, RedirectAttributes flash) {
        payments.register(user.getId(), id, receipt);
        flash.addFlashAttribute("success", "付款回执已登记，已通知申请人");
        return "redirect:/payments?paid=true";
    }
}
