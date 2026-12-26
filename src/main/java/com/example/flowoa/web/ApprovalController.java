package com.example.flowoa.web;

import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.flowoa.domain.ApprovalTask;
import com.example.flowoa.dto.ApprovalDecisionResult;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApprovalService;

@Controller
@RequestMapping("/approvals")
public class ApprovalController {

    private final ApprovalService approvalService;

    public ApprovalController(ApprovalService approvalService) {
        this.approvalService = approvalService;
    }

    @GetMapping
    public String pending(@AuthenticationPrincipal OaUserDetails user,
                          @RequestParam(defaultValue = "0") int page,
                          @RequestParam(defaultValue = "") String keyword,
                          @RequestParam(required = false) Long selected, @RequestParam Map<String, String> params,
                          Model model) {
        var origin = ApplicationOrigin.workspace(params);
        model.addAttribute("queue", new ApplicationOrigin.Queue(origin));
        Page<ApprovalTask> tasks = approvalService.pending(user.getId(), page, keyword);
        // 待办中心的分类、搜索和排序与审批队列不同。未命中本页时由原单详情校验权限，不能改选其他单据。
        if (selected != null && tasks.getContent().stream().noneMatch(t -> selected.equals(t.getApplication().getId()))) {
            if (origin != null) return "redirect:" + origin.detail(selected);
            return "redirect:/applications/" + selected + "#decision";
        }
        model.addAttribute("keyword", keyword.strip());
        model.addAttribute("tasks", tasks);
        model.addAttribute("pageNumbers", PageSupport.numbers(tasks));
        return "approvals/list";
    }

    @GetMapping("/history")
    public String history(@AuthenticationPrincipal OaUserDetails user,
                          @RequestParam(defaultValue = "0") int page, Model model) {
        Page<ApprovalTask> tasks = approvalService.history(user.getId(), page);
        model.addAttribute("tasks", tasks);
        model.addAttribute("pageNumbers", PageSupport.numbers(tasks));
        return "approvals/history";
    }

    @PostMapping("/tasks/{taskId}/decide")
    public String decide(@PathVariable Long taskId, @AuthenticationPrincipal OaUserDetails user,
                         @RequestParam String decision, @RequestParam(required = false) String comment,
                         @RequestParam(required = false) Long applicationId, @RequestParam Map<String, String> params,
                         RedirectAttributes redirectAttributes) {
        var result = approvalService.decide(taskId, user.getId(), decision, comment, applicationId);
        redirectAttributes.addFlashAttribute("success", feedback(decision, result));
        return ApplicationOrigin.redirect(result.getApplicationId(), params);
    }

    public record QueueResult(Long taskId, Long applicationId, String next, String message) {}

    @PostMapping(value = "/tasks/{taskId}/decide", params = "inline=true")
    public ResponseEntity<QueueResult> decideInline(@PathVariable Long taskId, @AuthenticationPrincipal OaUserDetails user,
            @RequestParam Long applicationId, @RequestParam String decision, @RequestParam(required = false) String comment) {
        try {
            var result = approvalService.decide(taskId, user.getId(), decision, comment, applicationId);
            return ResponseEntity.ok(new QueueResult(taskId, result.getApplicationId(), "advance", feedback(decision, result)));
        } catch (BusinessException conflict) {
            return ResponseEntity.status(409).body(new QueueResult(taskId, applicationId, "stay", conflict.getMessage()));
        }
    }

    private String feedback(String decision, ApprovalDecisionResult result) {
        String message;
        if ("return".equalsIgnoreCase(decision)) {
            message = "已通知申请人补正，原单据和审批意见已保留";
        } else if (!result.isApproved()) {
            message = "申请已驳回，并已通知申请人";
        } else if (result.isWaitingForOthers()) {
            message = "已记录您的意见，等待其他会签人审批";
        } else if (result.isFinished()) {
            message = "申请已通过，全部审批流程已完成";
        } else {
            message = "审批已通过，流程已流转至下一节点";
        }
        return message;
    }

    @PostMapping("/tasks/{taskId}/signers")
    public String addSigner(@PathVariable Long taskId, @AuthenticationPrincipal OaUserDetails user,
                            @RequestParam Long employeeId, @RequestParam String position, @RequestParam String reason,
                            @RequestParam Map<String, String> params, RedirectAttributes flash) {
        Long id = approvalService.addSigner(taskId, user.getId(), employeeId, position, reason);
        flash.addFlashAttribute("success", "BEFORE".equals(position) ? "已通知加签人，完成后将恢复原节点" : "已添加后加签，请继续处理当前审批");
        if (!"BEFORE".equals(position)) return ApplicationOrigin.redirect(id, params);
        var origin = ApplicationOrigin.workspace(params);
        return origin == null ? "redirect:/approvals" : "redirect:" + origin.href();
    }
}
