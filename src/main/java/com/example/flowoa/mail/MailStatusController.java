package com.example.flowoa.mail;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MailStatusController {
    private final MailService service;

    public MailStatusController(MailService service) {
        this.service = service;
    }

    @GetMapping("/admin/mail/status")
    public MailService.Status status() {
        return service.status();
    }
}
