package com.example.flowoa.web;

import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ExecutionService;
import com.example.flowoa.service.FulfillmentService;

@Controller
@RequestMapping("/applications")
public class ExecutionController {
    private final ExecutionService execution;
    private final EmployeeRepository employees;
    private final FulfillmentService fulfillment;

    public ExecutionController(ExecutionService execution, EmployeeRepository employees,
            FulfillmentService fulfillment) {
        this.execution = execution;
        this.employees = employees;
        this.fulfillment = fulfillment;
    }

    @GetMapping("/ledger")
    public String ledger(@AuthenticationPrincipal OaUserDetails user, @RequestParam(defaultValue = "false") boolean seal,
                         @RequestParam(defaultValue = "0") int page, Model model) {
        var actor = employees.findById(user.getId()).orElseThrow();
        var items = execution.ledger(user.getId(), seal, page);
        model.addAttribute("items", items);
        model.addAttribute("fulfillment", fulfillment.summarize(items.getContent()));
        model.addAttribute("seal", seal);
        model.addAttribute("custodian", execution.isCustodian(actor.getUsername()));
        return "applications/ledger";
    }

    @PostMapping("/{id}/record")
    public String record(@PathVariable Long id, @AuthenticationPrincipal OaUserDetails user, @RequestParam int line,
                         @RequestParam int quantity, @RequestParam String reference,
                         @RequestParam(required = false) String version, @RequestParam Map<String, String> params,
                         RedirectAttributes flash) {
        execution.register(user.getId(), id, line, quantity, reference, version);
        flash.addFlashAttribute("success", "已记录办理结果");
        return ApplicationOrigin.redirect(id, params) + "#execution";
    }
}
